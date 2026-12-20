package pku;

import java.util.Map;
import java.util.ArrayDeque;
import java.util.HashSet;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import pascal.taie.World;
import pascal.taie.analysis.ProgramAnalysis;
import pascal.taie.config.AnalysisConfig;
import pascal.taie.ir.IR;
import pascal.taie.language.classes.JMethod;
import pascal.taie.ir.exp.*;
import pascal.taie.ir.stmt.*;

import java.util.StringJoiner;
import org.sosy_lab.java_smt.api.ArrayFormulaManager;
import org.sosy_lab.java_smt.api.BooleanFormula;
import org.sosy_lab.java_smt.api.SolverException;
import static org.sosy_lab.java_smt.api.FormulaType.IntegerType;
import java.nio.file.*;
import java.util.TreeMap;

import org.sosy_lab.java_smt.SolverContextFactory;
import org.sosy_lab.java_smt.SolverContextFactory.Solvers;
import org.sosy_lab.java_smt.api.BooleanFormulaManager;
import org.sosy_lab.java_smt.api.IntegerFormulaManager;
import org.sosy_lab.java_smt.api.NumeralFormula.IntegerFormula;
import org.sosy_lab.java_smt.api.ProverEnvironment;
import org.sosy_lab.java_smt.api.SolverContext;
import org.sosy_lab.java_smt.api.SolverContext.ProverOptions;

/** Bounded symbolic execution of a static entry method. */
public class SymbolicExecution extends ProgramAnalysis<Void> {
    public static final String ID = "pku-se";
    public SymbolicExecution(AnalysisConfig config) { super(config); }
    private final Map<Integer, String> results = new HashMap<>();

    private final Map<Stmt, Integer> targets = new HashMap<>();
    private final Map<Integer, String> labels = new TreeMap<>();

    SolverContext context;
    ProverEnvironment prover;
    IntegerFormulaManager integers;
    BooleanFormulaManager booleans;
    ArrayFormulaManager arrays;
    private SymbolicFact initial;
    private boolean requireReturn;
    private static final int MAX_INPUT_LENGTH = 20;

    private void boundInput(IntegerFormula value, int min, int max) throws InterruptedException {
        prover.addConstraint(integers.greaterOrEquals(value, integers.makeNumber(min)));
        prover.addConstraint(integers.lessOrEquals(value, integers.makeNumber(max)));
    }

    private void solve(SymbolicFact fact) throws SolverException, InterruptedException {
        if (results.keySet().containsAll(fact.reached) || prover.isUnsat()) return;
        try (var model = prover.getModel()) {
            var values = new StringJoiner(" ");
            for (Var param : initial.pos.method().getIR().getParams()) {
                if (initial.refs.containsKey(param)) {
                    var array = initial.heap.get(initial.refs.get(param));
                    int length = model.evaluate(array.length()).intValue();
                    var elements = new ArrayList<Integer>(length);
                    for (int i = 0; i < length; i++) {
                        elements.add(model.evaluate(arrays.select(array.contents(), integers.makeNumber(i))).intValue());
                    }
                    values.add(elements.toString());
                } else {
                    values.add(model.evaluate(initial.varmap.get(param)).toString());
                }
            }
            String input = values.toString();
            fact.reached.forEach(id -> results.putIfAbsent(id, input));
        }
    }

    private void explore(SymbolicFact next, BooleanFormula guard) throws SolverException, InterruptedException {
        prover.push(guard);
        try {
            if (!prover.isUnsat()) dfs(next);
        } finally {
            prover.pop();
        }
    }

    private JMethod findEntry() {
        String name = World.get().getOptions().getInputClasses().get(0);
        String requested = getOptions().getString("method");
        String method = requested.isEmpty() ? name.substring(name.lastIndexOf('.') + 1) : requested;
        var matches = World.get().getClassHierarchy().getClass(name).getDeclaredMethods().stream()
                .filter(m -> m.isStatic() && !m.isNative() && m.getName().equals(method)).toList();
        if (matches.size() != 1) {
            throw new IllegalArgumentException("Expected one static method " + name + "." + method
                    + ", found " + matches.size() + ". Specify --method NAME.");
        }
        JMethod entry = matches.get(0);
        for (var type : entry.getParamTypes()) {
            if (!type.getName().equals("int") && !type.getName().equals("int[]")) {
                throw new IllegalArgumentException("Expected int or int[] parameters: " + entry);
            }
        }
        return entry;
    }

    private void selectTargets(IR ir) {
        targets.clear();
        labels.clear();
        int line = getOptions().getInt("line");
        if (line > 0) {
            for (Stmt stmt : ir) {
                if (stmt.getLineNumber() == line) {
                    targets.put(stmt, line);
                    labels.put(line, "L" + line);
                }
            }
        } else {
            // A directory may also contain unrelated entry methods and their markers.
            var todo = new ArrayDeque<JMethod>();
            var seen = new HashSet<JMethod>();
            todo.add(ir.getMethod());
            while (!todo.isEmpty()) {
                var method = todo.removeFirst();
                if (!seen.add(method)) continue;
                method.getIR().invokes(false).filter(Invoke::isStatic).forEach(call -> {
                    if (Markers.is(call, "reach")) {
                        int id = Markers.id(call);
                        targets.put(call, id);
                        labels.put(id, "reach #" + id);
                    } else if (!Markers.isMarker(call)) {
                        var callee = call.getMethodRef().resolve();
                        if (callee.getDeclaringClass().isApplication() && !callee.isNative()) todo.add(callee);
                    }
                });
            }
            if (targets.isEmpty()) {
                for (Stmt stmt : ir) {
                    if (stmt instanceof Return) {
                        targets.put(stmt, stmt.getIndex());
                        labels.put(stmt.getIndex(), "return L" + stmt.getLineNumber() + " [" + stmt.getIndex() + "]");
                    }
                }
            }
        }
        if (targets.isEmpty()) {
            throw new IllegalArgumentException("No executable target in " + ir.getMethod()
                    + (line > 0 ? " at line " + line : ""));
        }
    }

    private void dfs(SymbolicFact fact) throws SolverException, InterruptedException {
        if (results.size() == labels.size()) return;
        if (!fact.trace.addCount(fact.pos.id())) return;
        IR ir = fact.pos.method().getIR();
        Stmt stmt = ir.getStmt(fact.pos.id());
        Integer target = targets.get(stmt);
        if (target != null && fact.reached.add(target) && !requireReturn) {
            solve(fact);
            if (results.size() == labels.size()) return;
        }
        if (stmt instanceof Invoke invoke) {
            var exp = invoke.getInvokeExp();
            if (Markers.isMarker(invoke)) {
                dfs(fact.nxtStmt(fact, fact.pos.id() + 1));
            } else if (fact.eStack.depth < 4) {
                if (!invoke.isStatic() || !invoke.getMethodRef().getDeclaringClass().isApplication()) {
                    throw new UnsupportedOperationException("Expected a static application method: " + invoke);
                }
                JMethod method = exp.getMethodRef().resolve();
                IR calleeIR = method.getIR();
                List<Var> params = calleeIR.getParams();
                SymbolicFact newFact = new SymbolicFact(method, 0, fact, params, exp.getArgs(), invoke.getResult());
                dfs(newFact);
            }
        } else if (stmt instanceof Return ret) {
            if (fact.eStack.depth > 0) {
                SymbolicFact parent = fact.nxtStmt(fact.eStack.next, fact.eStack.next.pos.id() + 1);
                Var recVar = fact.eStack.returnVar;
                Var retedVar = ret.getValue();
                if (recVar != null && retedVar != null) {
                    parent.copyValue(fact, retedVar, recVar);
                }
                dfs(parent);
            } else if (requireReturn) {
                solve(fact);
            }
        } else if (stmt instanceof AssignStmt<?, ?> assign) {
            SymbolicFact nfact = fact.nxtStmt(fact, fact.pos.id() + 1);
            if (assign instanceof New alloc && alloc.getRValue() instanceof NewArray array) {
                var length = fact.varmap.get(array.getLength());
                var zero = integers.makeNumber(0);
                nfact.allocate(alloc.getLValue(), length, arrays.makeArray(IntegerType, IntegerType, zero));
                explore(nfact, integers.greaterOrEquals(length, zero));
                return;
            }
            if (assign instanceof LoadArray || assign instanceof StoreArray) {
                ArrayAccess access = assign instanceof LoadArray load
                        ? load.getArrayAccess() : ((StoreArray) assign).getArrayAccess();
                int ref = fact.refs.get(access.getBase());
                var array = fact.heap.get(ref);
                var index = fact.varmap.get(access.getIndex());
                if (assign instanceof LoadArray load) {
                    nfact.varmap.put(load.getLValue(), arrays.select(array.contents(), index));
                } else if (assign instanceof StoreArray store) {
                    var value = fact.varmap.get(store.getRValue());
                    nfact.heap.set(ref, new SymbolicFact.ArrayValue(array.length(),
                            arrays.store(array.contents(), index, value)));
                }
                explore(nfact, booleans.and(integers.greaterOrEquals(index, integers.makeNumber(0)),
                        integers.lessThan(index, array.length())));
                return;
            }
            if (assign instanceof AssignLiteral assignLit) {
                Var lvalue = assignLit.getLValue();
                Literal rvalue = assignLit.getRValue();
                if (rvalue instanceof IntLiteral intLit) {
                    nfact.assignLit(lvalue, intLit.getValue(), context);
                }
            } else if (assign instanceof Copy assignCp) {
                Var lvalue = assignCp.getLValue();
                Var rvalue = assignCp.getRValue();
                nfact.copyValue(fact, rvalue, lvalue);
            } else if (assign instanceof Binary bis) {
                Var lvalue = bis.getLValue();
                BinaryExp rhs = bis.getRValue();
                Var rvalue1 = rhs.getOperand1();
                Var rvalue2 = rhs.getOperand2();
                if (rhs instanceof ArithmeticExp arith) {
                    nfact.assignduo(lvalue, rvalue1, rvalue2, arith.getOperator(), context);
                }
            } else if (stmt instanceof Unary un) {
                Var lhs = un.getLValue();
                UnaryExp rhs = un.getRValue();
                Var rv = rhs.getOperand();
                if (rhs instanceof ArrayLengthExp) {
                    nfact.varmap.put(lhs, fact.heap.get(fact.refs.get(rv)).length());
                } else if (rhs instanceof NegExp) {
                    nfact.negate(rv, lhs, context);
                }
            } else {
                throw new UnsupportedOperationException("Unsupported assignment: " + stmt);
            }
            dfs(nfact);
        } else if (stmt instanceof If ifstmt) {
            ConditionExp cexp = ifstmt.getCondition();
            ConditionExp.Op op = cexp.getOperator();
            Var v1 = cexp.getOperand1();
            Var v2 = cexp.getOperand2();
            IntegerFormula f1 = fact.varmap.get(v1);
            IntegerFormula f2 = fact.varmap.get(v2);
            BooleanFormula condition;
            if (fact.refs.containsKey(v1)) {
                boolean same = fact.refs.get(v1).equals(fact.refs.get(v2));
                condition = booleans.makeBoolean(op == ConditionExp.Op.EQ ? same : !same);
            } else {
                condition = switch (op) {
                    case EQ -> integers.equal(f1, f2);
                    case NE -> booleans.not(integers.equal(f1, f2));
                    case LT -> integers.lessThan(f1, f2);
                    case LE -> integers.lessOrEquals(f1, f2);
                    case GT -> integers.greaterThan(f1, f2);
                    case GE -> integers.greaterOrEquals(f1, f2);
                };
            }
            explore(fact.nxtStmt(fact, ifstmt.getTarget().getIndex()), condition);
            explore(fact.nxtStmt(fact, fact.pos.id() + 1), booleans.not(condition));
        } else if (stmt instanceof Goto gotoStmt) {
            SymbolicFact nfact = fact.nxtStmt(fact, gotoStmt.getTarget().getIndex());
            dfs(nfact);
        } else if (stmt instanceof Nop) {
            dfs(fact.nxtStmt(fact, fact.pos.id() + 1));
        } else {
            throw new UnsupportedOperationException("Unsupported statement: " + stmt);
        }
    }

    @Override public Void analyze() {
        requireReturn = getOptions().getBoolean("require-return");
        JMethod entry = findEntry();
        IR ir = entry.getIR();
        selectTargets(ir);
        results.clear();
        try {
            context = SolverContextFactory.createSolverContext(Solvers.Z3);
            prover = context.newProverEnvironment(ProverOptions.GENERATE_MODELS);
            integers = context.getFormulaManager().getIntegerFormulaManager();
            booleans = context.getFormulaManager().getBooleanFormulaManager();
            arrays = context.getFormulaManager().getArrayFormulaManager();
            initial = new SymbolicFact(entry, 0, ir.getParams(), context);
            for (var value : initial.varmap.values()) boundInput(value, -10000, 10000);
            for (var array : initial.heap) {
                boundInput(array.length(), 0, MAX_INPUT_LENGTH);
                for (int i = 0; i < MAX_INPUT_LENGTH; i++) {
                    boundInput(arrays.select(array.contents(), integers.makeNumber(i)), -10000, 10000);
                }
            }
            dfs(initial);
        } catch (Exception e) {
            throw new RuntimeException(e);
        } finally {
            if (prover != null) prover.close();
            if (context != null) context.close();
        }
        var report = new ArrayList<String>();
        report.add("Entry: " + entry.getSignature());
        labels.forEach((id, label) -> report.add(label + ": " + (results.containsKey(id)
                ? "(" + results.get(id) + ")" : "no witness within bounds")));
        try {
            Files.write(World.get().getOptions().getOutputFile().toPath(), report);
        } catch (java.io.IOException e) { throw new java.io.UncheckedIOException(e); }
        return null;
    }
}
