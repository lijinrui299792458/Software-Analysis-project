package pku.relational;

import com.microsoft.z3.*;
import pascal.taie.ir.exp.Var;
import pascal.taie.ir.stmt.Stmt;

import java.math.BigInteger;
import java.util.*;

/** Track one expression at a time over the graph of symbolic transitions.
 * A missing interval denotes bottom, not an unconstrained value. */
final class TemplateFlow {
    private final Smt smt;
    private final Context z;
    private final State header;
    private final List<Var> locals;
    private final Map<Stmt, SymbolicPaths.Segment> segments;
    private final Map<Stmt, BoolExpr> base;
    private final NavigableSet<BigInteger> constants = new TreeSet<>();
    private final List<String> report;
    private final AssertionGoals terms;

    TemplateFlow(Smt smt, State header, List<Var> vars, Map<Stmt, SymbolicPaths.Segment> segments,
                 Map<Stmt, BoolExpr> base, NavigableSet<BigInteger> thresholds, List<String> report) {
        this.smt = smt;
        this.z = smt.z;
        this.header = header;
        this.locals = vars.stream().filter(v -> !v.getName().startsWith("%")).toList();
        this.segments = segments;
        this.base = base;
        this.report = report;
        // The same guard can be written as x-y <= k or y-x >= -k.
        constants.addAll(thresholds);
        thresholds.forEach(k -> constants.add(k.negate()));
        terms = new AssertionGoals(z, header, vars);
    }

    Map<Stmt, BoolExpr> infer(Map<Stmt, BoolExpr> initial, Domain domain, int rounds) {
        if (domain == Domain.INTERVAL) return base;
        int limit = domain == Domain.OCTAGON || domain == Domain.ASSERT ? 1 : rounds;
        if (limit == 0) return base;
        var grammar = expressions(domain);
        var prior = base;
        for (int round = 1; round <= limit; round++) {
            // Every expression sees the same, already proved, round input.
            var next = new LinkedHashMap<>(prior);
            var learned = new LinkedHashMap<Stmt, BoolExpr>();
            var examples = new LinkedHashMap<Stmt, List<String>>();
            for (var cut : segments.keySet()) {
                learned.put(cut, z.mkTrue());
                examples.put(cut, new ArrayList<>());
            }
            var budget = new SearchBudget(smt);
            boolean changed = false;
            for (var item : grammar.entrySet()) {
                if (!budget.visit()) break;
                var expr = item.getKey();
                var ranges = solve(expr, initial, prior);
                for (var cut : segments.keySet()) {
                    var range = ranges.get(cut);
                    var fact = constraint(expr, range);
                    if (fact.isTrue() || smt.impossible(next.get(cut), z.mkNot(fact))) continue;
                    changed = true;
                    learned.put(cut, z.mkAnd(learned.get(cut), fact));
                    next.put(cut, z.mkAnd(next.get(cut), fact));
                    var shown = examples.get(cut);
                    if (shown.size() < 6) shown.add(item.getValue() + " in " + (range == null ? "bottom" : range));
                }
                if (domain == Domain.GUIDED && covered(next)) break;
            }
            budget.report(report, "template round " + round);
            if (!changed) break;
            if (!inductive(initial, next, learned)) {
                report.add("  template check inconclusive, retaining previous bounds");
                break;
            }
            examples.forEach((cut, facts) -> report.add("  cutpoint [" + cut.getIndex()
                    + "] template intervals: " + facts));
            prior = next;
            if (domain == Domain.GUIDED && covered(prior)) break;
        }
        return prior;
    }

    private boolean covered(Map<Stmt, BoolExpr> known) {
        boolean hasExit = false;
        for (var e : segments.entrySet()) {
            if (e.getValue().exits().isEmpty()) continue;
            hasExit = true;
            if (!e.getValue().goals().covered(smt, known.get(e.getKey()))) return false;
        }
        return hasExit;
    }

    private boolean inductive(Map<Stmt, BoolExpr> initial, Map<Stmt, BoolExpr> known,
                              Map<Stmt, BoolExpr> learned) {
        for (var cut : segments.keySet()) {
            if (!smt.impossible(initial.get(cut), z.mkNot(learned.get(cut)))) return false;
            for (var edge : segments.get(cut).edges().entrySet()) {
                for (var path : edge.getValue()) {
                    var post = terms.post(learned.get(edge.getKey()), path);
                    if (!smt.impossible(known.get(cut), path.guard(), z.mkNot(post))) return false;
                }
            }
        }
        return true;
    }

    private Map<Stmt, Interval> solve(Expr<IntSort> expr, Map<Stmt, BoolExpr> initial,
                                      Map<Stmt, BoolExpr> prior) {
        var seeds = new LinkedHashMap<Stmt, Interval>();
        var thresholds = new TreeSet<>(constants);
        for (var cut : segments.keySet()) {
            var seed = range(initial.get(cut), expr);
            if (seed == null) continue;
            seeds.put(cut, seed);
            if (seed.lo() != null) thresholds.add(seed.lo());
            if (seed.hi() != null) thresholds.add(seed.hi());
        }
        var values = new LinkedHashMap<>(seeds);
        var work = new LinkedHashSet<>(seeds.keySet());
        boolean widened = false;
        while (!work.isEmpty()) {
            var source = work.iterator().next();
            work.remove(source);
            var pre = z.mkAnd(prior.get(source), constraint(expr, values.get(source)));
            for (var edge : segments.get(source).edges().entrySet()) {
                var target = edge.getKey();
                var old = values.get(target);
                if (Interval.TOP.equals(old)) continue;
                var image = transfer(expr, pre, edge.getValue(), old);
                if (image == null || image.equals(old)) continue;
                if (old != null && target.getIndex() <= source.getIndex()) {
                    var wide = old.widen(image, thresholds);
                    widened |= !wide.equals(image);
                    image = wide;
                }
                values.put(target, image);
                work.add(target);
            }
        }
        if (!widened) return values;

        // One synchronous narrowing pass. Recompute *all* incoming images,
        // including direct entries, using the same stabilized source map.
        var narrowed = new LinkedHashMap<>(seeds);
        for (var source : values.keySet()) {
            var pre = z.mkAnd(prior.get(source), constraint(expr, values.get(source)));
            for (var edge : segments.get(source).edges().entrySet()) {
                var target = edge.getKey();
                var image = transfer(expr, pre, edge.getValue(), narrowed.get(target));
                if (image != null) narrowed.put(target, image);
            }
        }
        // A timeout in the second pass may produce a less precise range.
        narrowed.replaceAll((cut, range) -> range.intersect(values.getOrDefault(cut, Interval.TOP)));
        narrowed.values().removeIf(Objects::isNull);
        return narrowed;
    }

    private Interval transfer(Expr<IntSort> expr, BoolExpr pre, List<State> paths, Interval accumulated) {
        for (var path : paths) {
            var post = terms.after(expr, path);
            var guard = z.mkAnd(pre, path.guard());
            if (accumulated != null && smt.impossible(guard, z.mkNot(constraint(post, accumulated)))) continue;
            var image = range(guard, post);
            if (image != null) accumulated = accumulated == null ? image : accumulated.join(image);
        }
        return accumulated;
    }

    private Interval range(BoolExpr guard, Expr<IntSort> expr) {
        if (guard.isFalse() || smt.impossible(guard)) return null;
        var lo = smt.minimum(guard, expr).orElse(null);
        var hi = smt.minimum(guard, z.mkUnaryMinus(expr)).map(BigInteger::negate).orElse(null);
        return new Interval(lo, hi);
    }

    private BoolExpr constraint(Expr<IntSort> expr, Interval range) {
        if (range == null) return z.mkFalse();
        if (range.equals(Interval.TOP)) return z.mkTrue();
        if (range.singleton()) return z.mkEq(expr, z.mkInt(range.lo().toString()));
        return z.mkAnd(range.lo() == null ? z.mkTrue() : z.mkGe(expr, z.mkInt(range.lo().toString())),
                range.hi() == null ? z.mkTrue() : z.mkLe(expr, z.mkInt(range.hi().toString())));
    }

    private Map<Expr<IntSort>, String> expressions(Domain domain) {
        var result = new LinkedHashMap<Expr<IntSort>, String>();
        var hints = new LinkedHashSet<BoolExpr>();
        for (var segment : segments.values()) {
            if (segment.goals() != null) hints.addAll(segment.goals().candidates());
        }
        if (domain == Domain.GUIDED) {
            for (var segment : segments.values()) {
                for (var paths : segment.edges().values()) {
                    for (var path : paths) terms.addGuardCandidates(hints, path.guard());
                }
            }
        }
        // A comparison suggests the difference of its sides. Its sign and
        // offset are never assumed, even at the point where it was observed.
        for (var hint : hints) {
            if (hint.isNot()) hint = (BoolExpr) hint.getArgs()[0];
            var args = hint.getArgs();
            var difference = z.mkSub((IntExpr) args[0], (IntExpr) args[1]);
            add(result, difference, terms.display(difference));
        }
        if (domain == Domain.ASSERT) return result;
        if (locals.size() > Invariants.GLOBAL_LIMIT) {
            report.add("  global enumeration skipped: " + locals.size() + " loop variables");
            return result;
        }
        var grammar = domain == Domain.UNIT || domain == Domain.OCTAGON
                ? Template.octagonalPairs(locals) : Template.grammar(locals);
        for (var t : grammar) add(result, t.apply(z, header), t.expression());
        return result;
    }

    private void add(Map<Expr<IntSort>, String> result, Expr<IntSort> expr, String name) {
        var simplified = expr.simplify();
        if (!simplified.isIntNum() && !result.containsKey(z.mkUnaryMinus(simplified).simplify())) {
            result.putIfAbsent(simplified, name);
        }
    }
}
