package pku.relational;

import com.microsoft.z3.*;
import pascal.taie.ir.IR;
import pascal.taie.ir.exp.*;
import pascal.taie.ir.stmt.*;
import pascal.taie.language.classes.Modifier;
import pascal.taie.util.graph.SCC;
import pascal.taie.util.graph.SimpleGraph;

import java.math.BigInteger;
import java.util.*;

/** Extract symbolic paths between cutpoints in each cyclic SCC. */
final class SymbolicPaths {
    static final class Fallback extends RuntimeException {
        Fallback(String reason) {
            super(reason);
        }
    }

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
            // SwitchStmt.getTargets() omits the default arm.
            if (stmt instanceof SwitchStmt sw) cfg.addEdge(stmt, sw.getDefaultTarget());
            if (stmt instanceof JumpStmt jump) {
                jump.getTargets().forEach(target -> cfg.addEdge(stmt, target));
            }
        }
    }

    private Stmt next(Stmt stmt) {
        return ir.getStmt(stmt.getIndex() + 1);
    }

    void analyze(Domain domain, int rounds, boolean forgetGuards) {
        int mark = report.size();
        if (!ir.getExceptionEntries().isEmpty()) {
            intervalMethod("exception handlers");
        } else {
            try {
                analyzePaths(domain, rounds, forgetGuards);
            } catch (Fallback failure) {
                // Restart from the real entry, never a truncated path prefix.
                report.subList(mark, report.size()).clear();
                possibleFailures.clear();
                incoming.clear();
                intervalMethod(failure.getMessage());
            }
        }
        int count = 0;
        for (Stmt stmt : ir) {
            if (!isFailure(stmt)) continue;
            count++;
            report.add("Assert L" + stmt.getLineNumber() + " [" + stmt.getIndex() + "]: "
                    + (possibleFailures.contains(stmt) ? "UNKNOWN" : "PROVED"));
        }
        if (count == 0) report.add("No assertion sites in IR");
    }

    private void intervalMethod(String reason) {
        var flow = new IntervalFlow(ir, new HashSet<>(ir.getStmts()));
        var start = new IntervalFlow.Env(Map.of());
        for (var v : ir.getParams()) {
            if (v.getType().getName().equals("boolean")) start = start.with(v, Interval.BOOL);
        }
        flow.seed(ir.getStmt(0), start);
        var states = flow.solve(report, "interval fallback: whole method, " + reason);
        for (Stmt s : states.keySet()) {
            if (isFailure(s)) possibleFailures.add(s);
        }
    }

    private void analyzePaths(Domain domain, int rounds, boolean forgetGuards) {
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
    }

    private List<State> take(Stmt stmt) {
        var states = incoming.remove(stmt);
        return states == null ? List.of() : states;
    }

    private void enqueue(Stmt stmt, State state) {
        var states = incoming.computeIfAbsent(stmt, key -> new ArrayList<>());
        if (states.size() >= 1024) throw new Fallback("path limit (1024) at [" + stmt.getIndex() + "]");
        states.add(state);
    }

    private void loop(Set<Stmt> body, Domain domain, int rounds, boolean forgetGuards,
                      List<List<Stmt>> suffix) {
        var entries = new LinkedHashMap<Stmt, List<State>>();
        var written = new HashSet<Var>();
        for (var s : body.stream().sorted(Comparator.comparingInt(Stmt::getIndex)).toList()) {
            if (s == ir.getStmt(0) || cfg.getPredsOf(s).stream().anyMatch(p -> !body.contains(p))) {
                entries.put(s, take(s));
            }
            s.getDef().filter(Var.class::isInstance).map(Var.class::cast).ifPresent(written::add);
        }
        var all = entries.values().stream().flatMap(Collection::stream).toList();
        if (all.isEmpty()) return;
        var cuts = new LinkedHashSet<>(entries.keySet());
        var order = cutOrder(body, cuts);
        var head = cuts.iterator().next();
        var header = header(all, written);
        // Use a common symbolic vocabulary, with a separate predicate at each
        // cutpoint. A local may first be assigned between two cutpoints.
        if (cuts.size() > 1) {
            for (var v : ir.getVars()) {
                if (written.contains(v)) {
                    header.values().computeIfAbsent(v, k -> z.mkFreshConst(k.getName(), z.getIntSort()));
                }
            }
        }
        var vars = new ArrayList<>(header.values().keySet());
        vars.retainAll(written);
        var frame = joinEntries(all, header, written);
        report.add("Loop L" + head.getLineNumber() + " [" + head.getIndex() + "]"
                + " cutpoints=" + cuts.stream().map(Stmt::getIndex).toList() + ", entries=" + entries.size());
        int mark = report.size();
        var segments = new LinkedHashMap<Stmt, Segment>();
        Map<Stmt, BoolExpr> invariants;
        Map<Stmt, IntervalFlow.Env> flow = null;
        try {
            for (var cut : cuts) {
                var goals = domain.usesAssertions() && (domain == Domain.ASSERT || rounds > 0)
                        ? new AssertionGoals(z, header, vars) : null;
                segments.put(cut, trace(cut, cuts, order, header, goals, forgetGuards, suffix));
            }
            if (cuts.size() == 1) {
                // The original search specializes the same edge obligations
                // to one predicate and self-transitions.
                var segment = segments.get(head);
                var initial = joinEntries(all, header, Set.of());
                var back = segment.edges().getOrDefault(head, List.of());
                var predicate = new Invariants(smt, vars, header, initial, frame, back, report)
                        .infer(domain, rounds, segment.goals());
                invariants = Map.of(head, predicate.orElseThrow(() -> new Fallback("induction check inconclusive")));
            } else {
                flow = intervals(body, entries, "cutpoint bounds");
                var base = new LinkedHashMap<Stmt, BoolExpr>();
                var initial = new LinkedHashMap<Stmt, BoolExpr>();
                for (var cut : cuts) {
                    base.put(cut, z.mkAnd(frame, bounds(header, flow.get(cut))));
                    initial.put(cut, joinEntries(entries.getOrDefault(cut, List.of()), header, Set.of()));
                }
                invariants = new TemplateFlow(smt, header, vars, segments, base, IntervalFlow.thresholds(ir), report)
                        .infer(initial, domain, rounds);
            }
        } catch (Fallback failure) {
            report.subList(mark, report.size()).clear();
            flow = intervals(body, entries, "interval fallback: " + failure.getMessage());
            intervalExits(body, written, header, frame, flow);
            return;
        }
        for (var source : cuts) {
            for (var exit : segments.get(source).exits().entrySet()) {
                for (var state : exit.getValue()) {
                    var condition = invariants.get(source);
                    if (flow != null) condition = z.mkAnd(condition, bounds(state, flow.get(exit.getKey())));
                    branch(exit.getKey(), state, condition);
                }
            }
        }
    }

    record Segment(Map<Stmt, List<State>> edges, Map<Stmt, List<State>> exits, AssertionGoals goals) {}

    // Execute the source once. All subsequent arrivals at any cutpoint
    // (including a self-loop) remain in the inbox until we collect the edges.
    private Segment trace(Stmt source, Set<Stmt> cuts, List<Stmt> order, State header,
                          AssertionGoals goals, boolean forgetGuards, List<List<Stmt>> suffix) {
        var outer = incoming;
        incoming = new LinkedHashMap<>();
        try {
            step(source, new State(new HashMap<>(header.values()), z.mkTrue()), goals);
            for (Stmt s : order) {
                for (State state : take(s)) step(s, state, goals);
            }
            var edges = new LinkedHashMap<Stmt, List<State>>();
            for (var target : cuts) {
                var paths = take(target);
                if (paths.isEmpty()) continue;
                if (forgetGuards) paths = paths.stream().map(p -> new State(p.values(), z.mkTrue())).toList();
                edges.put(target, paths);
            }
            var exits = incoming;
            if (goals != null) preview(exits, suffix, goals);
            return new Segment(edges, exits, goals);
        } finally {
            incoming = outer;
        }
    }

    private State header(List<State> entries, Set<Var> written) {
        // Fresh symbols only for loop-carried variables. Constants and immutable
        // inputs retain their original expressions and path constraints.
        var header = new State(new LinkedHashMap<>(), z.mkTrue());
        for (var v : ir.getVars()) {
            if (entries.stream().anyMatch(e -> !e.values().containsKey(v))) continue;
            var first = entries.get(0).get(v);
            boolean shared = !written.contains(v) && entries.stream().allMatch(e -> first.equals(e.get(v)));
            header.values().put(v, shared ? first : z.mkFreshConst(v.getName(), z.getIntSort()));
        }
        return header;
    }

    private IntervalFlow.Env project(State state) {
        var bounds = new HashMap<Var, Interval>();
        state.values().forEach((v, value) -> {
            if (value instanceof IntNum n) {
                bounds.put(v, Interval.point(n.getBigInteger()));
            } else {
                var lo = smt.minimum(state.guard(), value).orElse(null);
                var hi = smt.minimum(state.guard(), z.mkUnaryMinus(value)).map(BigInteger::negate).orElse(null);
                if (lo != null || hi != null) bounds.put(v, new Interval(lo, hi));
            }
        });
        return new IntervalFlow.Env(bounds);
    }

    private Map<Stmt, IntervalFlow.Env> intervals(Set<Stmt> body, Map<Stmt, List<State>> entries,
                                                  String label) {
        var flow = new IntervalFlow(ir, body);
        entries.forEach((s, paths) -> paths.forEach(p -> flow.seed(s, project(p))));
        return flow.solve(report, label);
    }

    private BoolExpr bounds(State state, IntervalFlow.Env env) {
        if (env == null) return z.mkFalse();
        var terms = new ArrayList<BoolExpr>();
        state.values().forEach((v, x) -> {
            var range = env.get(v);
            if (range.lo() != null) terms.add(z.mkGe(x, z.mkInt(range.lo().toString())));
            if (range.hi() != null) terms.add(z.mkLe(x, z.mkInt(range.hi().toString())));
        });
        return smt.and(terms);
    }

    private void intervalExits(Set<Stmt> body, Set<Var> written, State header, BoolExpr frame,
                               Map<Stmt, IntervalFlow.Env> states) {
        for (Stmt target : ir) {
            if (body.contains(target) || !states.containsKey(target)) continue;
            var env = new HashMap<>(header.values());
            var ranges = new ArrayList<String>();
            for (Var v : ir.getVars()) {
                // Discard every overwritten expression, even when its exit
                // interval is top. A local may first be defined in this SCC.
                var range = states.get(target).get(v);
                if (written.contains(v)) {
                    env.remove(v);
                    String type = v.getType().getName();
                    if (!type.equals("int") && !type.equals("boolean")) continue;
                    env.put(v, range.singleton() ? z.mkInt(range.lo().toString())
                            : z.mkFreshConst(v.getName(), z.getIntSort()));
                }
                if (!env.containsKey(v) || range.equals(Interval.TOP)) continue;
                if (!v.isConst() && !v.getName().startsWith("%")) ranges.add(v.getName() + "=" + range);
            }
            report.add("  exit [" + target.getIndex() + "] intervals: " + ranges);
            var exit = new State(env, frame);
            enqueue(target, exit.branch(z, bounds(exit, states.get(target))));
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
        } catch (Fallback unsupported) {
            // The real pass may prune this path. Otherwise it falls back to intervals.
            goals.incomplete();
        }
    }

    private BoolExpr joinEntries(List<State> entries, State header, Set<Var> omit) {
        var alternatives = new ArrayList<BoolExpr>();
        for (var entry : entries) {
            var terms = new ArrayList<BoolExpr>();
            terms.add(entry.guard());
            header.values().forEach((v, value) -> {
                // A variable absent on this incoming path is unconstrained.
                var input = entry.values().get(v);
                if (!omit.contains(v) && input != null && !value.equals(input)) terms.add(z.mkEq(value, input));
            });
            alternatives.add(smt.and(terms));
        }
        return smt.or(alternatives);
    }

    // Kahn's algorithm on the graph without the external entries. If it
    // stalls, follow remaining predecessors to a cycle and cut one vertex.
    private List<Stmt> cutOrder(Set<Stmt> body, Set<Stmt> cuts) {
        var pending = new TreeMap<Stmt, Integer>(Comparator.comparingInt(Stmt::getIndex));
        var ready = new PriorityQueue<Stmt>(Comparator.comparingInt(Stmt::getIndex));
        for (Stmt s : body) {
            if (cuts.contains(s)) continue;
            int degree = (int) cfg.getPredsOf(s).stream()
                    .filter(p -> body.contains(p) && !cuts.contains(p)).count();
            pending.put(s, degree);
            if (degree == 0) ready.add(s);
        }
        var order = new ArrayList<Stmt>();
        while (!pending.isEmpty()) {
            Stmt s;
            if (ready.isEmpty()) {
                s = pending.firstKey();
                var seen = new HashSet<Stmt>();
                while (seen.add(s)) {
                    s = cfg.getPredsOf(s).stream().filter(pending::containsKey)
                            .min(Comparator.comparingInt(Stmt::getIndex)).orElseThrow();
                }
                cuts.add(s);
            } else {
                s = ready.remove();
                order.add(s);
            }
            pending.remove(s);
            for (var t : cfg.getSuccsOf(s)) {
                if (pending.containsKey(t) && pending.merge(t, -1, Integer::sum) == 0) ready.add(t);
            }
        }
        return order;
    }

    private void branch(Stmt target, State state, BoolExpr test) {
        if (!smt.impossible(state.guard(), test)) enqueue(target, state.branch(z, test));
    }

    private State fresh(State state, Var var, String type) {
        if (!type.equals("int") && !type.equals("boolean")) {
            throw new Fallback("Unsupported scalar type " + type);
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
        if (s instanceof SwitchStmt jump) {
            var x = state.get(jump.getVar());
            var cases = new ArrayList<BoolExpr>();
            for (var arm : jump.getCaseTargets()) {
                var test = z.mkEq(x, z.mkInt(arm.first()));
                cases.add(test);
                branch(arm.second(), state, test);
            }
            branch(jump.getDefaultTarget(), state, z.mkNot(smt.or(cases)));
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
        } else if (s instanceof LoadField f && isAssertionFlag(f)) {
            env.put(f.getLValue(), z.mkInt(0));
        } else if (s instanceof Invoke call && call.isStatic()) {
            var ref = call.getMethodRef();
            if (isAssume(call)) {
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

    static boolean isAssertionFlag(LoadField f) {
        return f.isStatic() && f.getFieldRef().getName().equals("$assertionsDisabled")
                && Modifier.hasSynthetic(f.getFieldRef().resolve().getModifiers());
    }

    static boolean isAssume(Invoke call) {
        return call.isStatic() && call.getMethodRef().getDeclaringClass().getName().equals("benchmark.internal.Benchmark")
                && call.getMethodRef().getName().equals("assume");
    }

    private static Fallback unsupported(Stmt stmt) {
        return new Fallback("Unsupported IR at L" + stmt.getLineNumber() + ": " + stmt);
    }
}
