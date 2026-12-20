package pku;

import java.util.ArrayList;
import java.util.Map;
import java.util.HashMap;
import java.util.Set;
import java.util.HashSet;
import java.util.List;
import pascal.taie.ir.exp.*;
import pascal.taie.language.type.ArrayType;
import pascal.taie.language.classes.JMethod;

import org.sosy_lab.java_smt.api.ArrayFormula;
import static org.sosy_lab.java_smt.api.FormulaType.IntegerType;
import org.sosy_lab.java_smt.api.NumeralFormula.IntegerFormula;
import org.sosy_lab.java_smt.api.SolverContext;

public class SymbolicFact {
    public Map<Var, IntegerFormula> varmap;
    record ArrayValue(IntegerFormula length, ArrayFormula<IntegerFormula, IntegerFormula> contents) {}
    // Each allocation gets a fresh index, even for arrays with identical contents.
    final Map<Var, Integer> refs = new HashMap<>();
    final List<ArrayValue> heap = new ArrayList<>();
    final Set<Integer> reached = new HashSet<>();

    void allocate(Var target, IntegerFormula length, ArrayFormula<IntegerFormula, IntegerFormula> contents) {
        refs.put(target, heap.size());
        heap.add(new ArrayValue(length, contents));
    }

    public static class ExecutionStack {
        int depth;
        SymbolicFact next;
        Var returnVar;
        public ExecutionStack () {
            depth = 0; next = null; returnVar = null;
        }
        public ExecutionStack (int x, SymbolicFact p, Var ret) {
            depth = x; next = p; returnVar = ret;
        }

        public class IterationTrace {
            public Map<Integer, Integer> depmap;
            // Allow 64 loop iterations and one final condition check.
            private int lim = 65;
            public IterationTrace () {
                depmap = new HashMap <> ();
            }
            public boolean addCount(Integer id) {
                if (depmap.containsKey(id)) {
                    Integer cnt = depmap.get(id);
                    if (cnt >= lim) {
                        return false;
                    }
                    else {
                        depmap.put(id, cnt + 1);
                        return true;
                    }
                }
                depmap.put(id, 1);
                return true;
            }
        }
    }
    ExecutionStack eStack;
    ExecutionStack.IterationTrace trace;
    public record Position(JMethod method, Integer id) {};
    Position pos;
    public SymbolicFact (JMethod method, Integer id, List<Var> vars, SolverContext context) {
        varmap = new HashMap<>();
        var integers = context.getFormulaManager().getIntegerFormulaManager();
        pos = new Position(method, id);
        eStack = new ExecutionStack();
        trace = eStack.new IterationTrace();
        for (int i = 0; i < vars.size(); i++) {
            Var param = vars.get(i);
            if (param.getType() instanceof ArrayType) {
                var arrays = context.getFormulaManager().getArrayFormulaManager();
                allocate(param, integers.makeVariable("len_" + i),
                        arrays.makeArray("arg_" + i, IntegerType, IntegerType));
            } else {
                varmap.put(param, integers.makeVariable("arg_" + i));
            }
        }
    }
    public SymbolicFact (JMethod method, Integer id, SymbolicFact parent, List<Var> params, List<Var> args, Var ret) {
        varmap = new HashMap<>();
        pos = new Position(method, id);
        eStack = new ExecutionStack(parent.eStack.depth + 1, parent, ret);
        trace = eStack.new IterationTrace();
        heap.addAll(parent.heap);
        reached.addAll(parent.reached);
        if (params.size() != args.size()) {
            throw new RuntimeException("Parameter and argument size mismatch");
        }
        for (int i = 0; i < params.size(); i++) {
            Var param = params.get(i);
            Var arg = args.get(i);
            copyValue(parent, arg, param);
        }
    }
    public SymbolicFact (JMethod method, Integer id, SymbolicFact parent) {
        pos = new Position(method, id);
        eStack = parent == null ? new ExecutionStack()
                : new ExecutionStack(parent.eStack.depth + 1, parent, null);
        trace = eStack.new IterationTrace();
        varmap = new HashMap<>();
    }
    // On return restore the caller's locals, keeping the path state of the callee.
    public SymbolicFact nxtStmt(SymbolicFact frame, Integer id) {
        SymbolicFact fact = new SymbolicFact(frame.pos.method, id, null);
        fact.eStack = frame.eStack;
        fact.varmap.putAll(frame.varmap);
        fact.refs.putAll(frame.refs);
        fact.trace.depmap.putAll(frame.trace.depmap);
        fact.heap.addAll(heap);
        fact.reached.addAll(reached);
        return fact;
    }

    void copyValue(SymbolicFact source, Var src, Var target) {
        if (src.getType() instanceof ArrayType) {
            refs.put(target, source.refs.get(src));
        } else {
            varmap.put(target, source.varmap.get(src));
        }
    }
    public void assignLit(Var var, Integer value, SolverContext context) {
        IntegerFormula literal = context.getFormulaManager().getIntegerFormulaManager().makeNumber(value);
        varmap.put(var, literal);
    }
    public void assignduo(Var tar, Var src1, Var src2, ArithmeticExp.Op op, SolverContext context) {
        IntegerFormula value1 = varmap.get(src1);
        IntegerFormula value2 = varmap.get(src2);
        IntegerFormula result;
        switch (op) {
            case ADD -> result = context.getFormulaManager().getIntegerFormulaManager().add(value1, value2);
            case SUB -> result = context.getFormulaManager().getIntegerFormulaManager().subtract(value1, value2);
            case MUL -> result = context.getFormulaManager().getIntegerFormulaManager().multiply(value1, value2);
            default -> throw new RuntimeException("Unsupported arithmetic operation");
        }
        varmap.put(tar, result);
    }
    public void negate(Var src, Var tar, SolverContext context) {
        IntegerFormula value = varmap.get(src);
        IntegerFormula negatedValue = context.getFormulaManager().getIntegerFormulaManager().negate(value);
        varmap.put(tar, negatedValue);
    }
}
