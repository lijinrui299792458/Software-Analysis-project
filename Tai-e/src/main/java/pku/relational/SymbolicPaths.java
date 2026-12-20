package pku.relational;

import com.microsoft.z3.*;
import pascal.taie.ir.IR;
import pascal.taie.ir.exp.*;
import pascal.taie.ir.stmt.*;
import pascal.taie.language.classes.Modifier;
import pascal.taie.util.graph.SCC;
import pascal.taie.util.graph.SimpleGraph;

import java.util.*;

/** Execute acyclic paths, cutting each single-entry SCC at its header. */
final class SymbolicPaths {
    private final IR ir;
    private final Smt smt;
    private final Context z;
    private final List<String> report;
    private final SimpleGraph<Stmt> cfg = new SimpleGraph<>();
    private Map<Stmt, List<State>> incoming = new HashMap<>();
    private final Set<Stmt> possibleFailures = new HashSet<>();

    SymbolicPaths(IR ir, Smt smt, List<String> report) {
        this.ir = ir;
        this.smt = smt;
        this.z = smt.z;
        this.report = report;
        for (Stmt stmt : ir) {
            cfg.addNode(stmt);
            if (stmt.canFallThrough()) cfg.addEdge(stmt, next(stmt));
            if (stmt instanceof JumpStmt jump) {
                jump.getTargets().forEach(target -> cfg.addEdge(stmt, target));
            }
        }
    }

    private Stmt next(Stmt stmt) {
        return ir.getStmt(stmt.getIndex() + 1);
    }

    void analyze(Domain domain, int rounds, boolean forgetGuards) {
        if (forgetGuards) report.add("Ablation: back-edge guards omitted during induction");
        var start = new State(new HashMap<>(), z.mkTrue());
        for (Var param : ir.getParams()) start = fresh(start, param, param.getType().getName());
        enqueue(ir.getStmt(0), start);
        // Tarjan emits the condensation graph in reverse topological order.
        var components = new ArrayList<>(new SCC<>(cfg).getComponents());
        Collections.reverse(components);
        for (int i = 0; i < components.size(); i++) {
            var component = components.get(i);
            Stmt first = component.get(0);
            if (component.size() == 1 && !cfg.hasEdge(first, first)) {
                for (var state : take(first)) step(first, state, null);
            } else {
                loop(new HashSet<>(component), domain, rounds, forgetGuards, components.subList(i + 1, components.size()));
            }
        }
        if (!incoming.isEmpty()) throw new IllegalStateException("Unprocessed control-flow edges");
        int count = 0;
        for (Stmt stmt : ir) {
            if (!isFailure(stmt)) continue;
            count++;
            report.add("Assert L" + stmt.getLineNumber() + " [" + stmt.getIndex() + "]: "
                    + (possibleFailures.contains(stmt) ? "UNKNOWN" : "PROVED"));
        }
        if (count == 0) report.add("No assertion sites in IR");
    }

    private List<State> take(Stmt stmt) {
        var states = incoming.remove(stmt);
        return states == null ? List.of() : states;
    }

    private void enqueue(Stmt stmt, State state) {
        var states = incoming.computeIfAbsent(stmt, key -> new ArrayList<>());
        if (states.size() >= 1024) throw new IllegalArgumentException("Too many paths at " + stmt);
        states.add(state);
    }

    private void loop(Set<Stmt> body, Domain domain, int rounds, boolean forgetGuards,
                      List<List<Stmt>> suffix) {
        var heads = body.stream().filter(s -> s == ir.getStmt(0)
                || cfg.getPredsOf(s).stream().anyMatch(p -> !body.contains(p))).toList();
        if (heads.size() != 1) throw new IllegalArgumentException("Expected a single loop entry");
        Stmt head = heads.get(0);
        var order = iterationOrder(head, body);
        var entries = take(head);
        if (entries.isEmpty()) return;

        var written = new HashSet<Var>();
        for (var s : body) {
            s.getDef().filter(Var.class::isInstance).map(Var.class::cast).ifPresent(written::add);
        }
        // Fresh symbols only for loop-carried variables. Constants and immutable
        // inputs retain their original expressions and path constraints.
        var vars = new ArrayList<Var>();
        var header = new State(new LinkedHashMap<>(), z.mkTrue());
        for (var v : ir.getVars()) {
            if (entries.stream().anyMatch(e -> !e.values().containsKey(v))) continue;
            var first = entries.get(0).get(v);
            if (written.contains(v)) vars.add(v);
            boolean shared = !written.contains(v) && entries.stream().allMatch(e -> first.equals(e.get(v)));
            header.values().put(v, shared ? first : z.mkFreshConst(v.getName(), z.getIntSort()));
        }
        BoolExpr initial = joinEntries(entries, header, Set.of());
        BoolExpr frame = joinEntries(entries, header, written);
        // Keep loop exits separate from paths that bypassed the loop.
        var goals = domain.usesAssertions() && (domain == Domain.ASSERT || rounds > 0)
                ? new AssertionGoals(z, header, vars) : null;
        var outer = incoming;
        incoming = new LinkedHashMap<>();
        enqueue(head, new State(new HashMap<>(header.values()), z.mkTrue()));
        for (Stmt s : order) {
            for (State state : take(s)) step(s, state, goals);
        }
        var back = take(head);
        // Overapproximation for the controlled experiment. Exit paths and
        // assertion checks retain their original guards in both modes.
        if (forgetGuards) back = back.stream().map(p -> new State(p.values(), z.mkTrue())).toList();
        var exits = incoming;
        if (goals != null) preview(exits, suffix, goals);
        incoming = outer;
        report.add("Loop L" + head.getLineNumber() + " [" + head.getIndex() + "]");
        var invariant = new Invariants(smt, vars, header, initial, frame, back, report).infer(domain, rounds, goals);
        for (var exit : exits.entrySet()) {
            for (var state : exit.getValue()) branch(exit.getKey(), state, invariant);
        }
    }

    // Preview only this loop's exits, before assuming any inferred facts.
    // Copy environments because step mutates them in place. Do not propagate
    // speculative failures into the actual report or cross another loop.
    private void preview(Map<Stmt, List<State>> exits, List<List<Stmt>> suffix, AssertionGoals goals) {
        incoming = new LinkedHashMap<>();
        try {
            exits.forEach((target, states) -> states.forEach(state ->
                    enqueue(target, new State(new HashMap<>(state.values()), state.guard()))));
            for (var component : suffix) {
                if (incoming.isEmpty()) break;
                var s = component.get(0);
                if (component.size() > 1 || cfg.hasEdge(s, s)) {
                    if (component.stream().anyMatch(incoming::containsKey)) {
                        goals.incomplete();
                        break;
                    }
                } else {
                    for (var state : take(s)) step(s, state, goals);
                }
            }
            if (!incoming.isEmpty()) goals.incomplete();
        } catch (IllegalArgumentException unsupported) {
            // The real pass may prune this path. Otherwise it reports the error.
            goals.incomplete();
        }
    }

    private BoolExpr joinEntries(List<State> entries, State header, Set<Var> omit) {
        var alternatives = new ArrayList<BoolExpr>();
        for (var entry : entries) {
            var terms = new ArrayList<BoolExpr>();
            terms.add(entry.guard());
            header.values().forEach((v, value) -> {
                if (!omit.contains(v) && !value.equals(entry.get(v))) terms.add(z.mkEq(value, entry.get(v)));
            });
            alternatives.add(smt.and(terms));
        }
        return smt.or(alternatives);
    }

    private List<Stmt> iterationOrder(Stmt head, Set<Stmt> body) {
        var pending = new HashMap<Stmt, Integer>();
        for (Stmt s : body) {
            int degree = (int) cfg.getPredsOf(s).stream().filter(body::contains).count();
            pending.put(s, degree);
        }
        var ready = new PriorityQueue<>(Comparator.comparingInt(Stmt::getIndex));
        ready.add(head);
        var order = new ArrayList<Stmt>();
        while (!ready.isEmpty()) {
            var s = ready.remove();
            order.add(s);
            for (Stmt t : cfg.getSuccsOf(s)) {
                if (body.contains(t) && t != head && pending.merge(t, -1, Integer::sum) == 0) ready.add(t);
            }
        }
        if (order.size() != body.size()) {
            throw new IllegalArgumentException("Nested loop at L" + head.getLineNumber());
        }
        return order;
    }

    private void branch(Stmt target, State state, BoolExpr test) {
        if (!smt.impossible(state.guard(), test)) enqueue(target, state.branch(z, test));
    }

    private State fresh(State state, Var var, String type) {
        if (!type.equals("int") && !type.equals("boolean")) {
            throw new IllegalArgumentException("Unsupported scalar type " + type);
        }
        var x = z.mkFreshConst(var.getName(), z.getIntSort());
        state.values().put(var, x);
        return type.equals("boolean")
                ? state.branch(z, z.mkAnd(z.mkLe(z.mkInt(0), x), z.mkLe(x, z.mkInt(1)))) : state;
    }

    // Recognize javac's failure block. An ordinary allocation must never
    // silently terminate the path and hide a later assertion.
    private boolean isFailure(Stmt stmt) {
        if (!(stmt instanceof New n) || !n.getRValue().getType().getName().equals("java.lang.AssertionError")
                || stmt.getIndex() + 2 >= ir.getStmts().size()) return false;
        return next(n) instanceof Invoke init && init.isSpecial()
                && init.getMethodRef().getName().equals("<init>")
                && next(init) instanceof Throw failure && failure.getExceptionRef() == n.getLValue();
    }

    private void step(Stmt s, State state, AssertionGoals goals) {
        var env = state.values();
        if (s instanceof Return) return;
        if (isFailure(s)) {
            if (goals != null) goals.failure(state.guard());
            else if (!smt.impossible(state.guard())) possibleFailures.add(s);
            return;
        }
        if (s instanceof Goto jump) {
            enqueue(jump.getTarget(), state);
            return;
        }
        if (s instanceof If jump) {
            var c = jump.getCondition();
            var a = state.get(c.getOperand1());
            var b = state.get(c.getOperand2());
            BoolExpr test = switch (c.getOperator()) {
                case EQ -> z.mkEq(a, b);
                case NE -> z.mkNot(z.mkEq(a, b));
                case LT -> z.mkLt(a, b);
                case LE -> z.mkLe(a, b);
                case GT -> z.mkGt(a, b);
                case GE -> z.mkGe(a, b);
            };
            if (goals != null) {
                if (isFailure(jump.getTarget())) goals.comparison(test, true);
                if (isFailure(next(s))) goals.comparison(test, false);
            }
            branch(jump.getTarget(), state, test);
            branch(next(s), state, z.mkNot(test));
            return;
        }
        if (s instanceof AssignLiteral lit && lit.getRValue() instanceof IntLiteral n) {
            env.put(lit.getLValue(), z.mkInt(n.getValue()));
        } else if (s instanceof Copy copy) {
            env.put(copy.getLValue(), state.get(copy.getRValue()));
        } else if (s instanceof Unary neg && neg.getRValue() instanceof NegExp exp) {
            env.put(neg.getLValue(), z.mkUnaryMinus(state.get(exp.getOperand())));
        } else if (s instanceof Binary bin && bin.getRValue() instanceof ArithmeticExp exp) {
            var a = state.get(exp.getOperand1());
            var b = state.get(exp.getOperand2());
            env.put(bin.getLValue(), switch (exp.getOperator()) {
                case ADD -> z.mkAdd(a, b);
                case SUB -> z.mkSub(a, b);
                case MUL -> {
                    if (!a.isIntNum() && !b.isIntNum()) throw unsupported(s);
                    yield z.mkMul(a, b);
                }
                default -> throw unsupported(s);
            });
        } else if (s instanceof LoadField f && f.isStatic()
                && f.getFieldRef().getName().equals("$assertionsDisabled")
                && Modifier.hasSynthetic(f.getFieldRef().resolve().getModifiers())) {
            env.put(f.getLValue(), z.mkInt(0));
        } else if (s instanceof Invoke call && call.isStatic()) {
            var ref = call.getMethodRef();
            if (ref.getDeclaringClass().getName().equals("benchmark.internal.Benchmark")
                    && ref.getName().equals("assume")) {
                var arg = state.get(call.getInvokeExp().getArg(0));
                branch(next(s), state, z.mkEq(arg, z.mkInt(1)));
                return;
            }
            if (call.getResult() != null) state = fresh(state, call.getResult(), ref.getReturnType().getName());
        } else if (!(s instanceof Nop)) {
            throw unsupported(s);
        }
        enqueue(next(s), state);
    }

    private static IllegalArgumentException unsupported(Stmt stmt) {
        return new IllegalArgumentException("Unsupported IR at L" + stmt.getLineNumber() + ": " + stmt);
    }
}
