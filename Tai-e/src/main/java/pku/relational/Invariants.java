package pku.relational;

import com.microsoft.z3.*;
import pascal.taie.ir.exp.Var;

import java.math.BigInteger;
import java.util.*;

/** Infer fixed bounds, then search for inductive affine predicates. */
final class Invariants {
    private static final int CONSTANT_LIMIT = 32;
    private static final int GLOBAL_LIMIT = 8;
    private static final int LOCAL_TRIPLES = 5;
    private static final int GUARD_PASSES = 3;

    private final Smt smt;
    private final Context z;
    private final List<Var> vars;
    private final List<Template> unary;
    private final State head;
    private final BoolExpr initial;
    private final BoolExpr frame;
    private final List<State> back;
    private final List<String> report;
    private final List<Fact> facts = new ArrayList<>();
    private final List<BoolExpr> provedGoals = new ArrayList<>();
    private final Map<Var, BigInteger> entryConstants = new HashMap<>();
    private final Map<Template, Bounds> entryBounds = new HashMap<>();

    private record Bounds(Optional<BigInteger> lower, Optional<BigInteger> upper) {}

    private record Transition(Map<Var, BigInteger> before, Map<Var, BigInteger> after) {}

    Invariants(Smt smt, List<Var> vars, State head, BoolExpr initial,
               BoolExpr frame, List<State> back, List<String> report) {
        this.smt = smt;
        this.z = smt.z;
        this.vars = vars;
        this.unary = vars.stream().map(v -> new Template(List.of(v), new int[]{1})).toList();
        this.head = head;
        this.initial = initial;
        this.frame = frame;
        this.back = back;
        this.report = report;
    }

    // +1 denotes template >= bound, -1 denotes <=, and 0 denotes equality.
    record Fact(Template template, int direction, BigInteger bound) {
        BoolExpr condition(Context z, State state) {
            var x = template.apply(z, state);
            var n = z.mkInt(bound.toString());
            return direction == 0 ? z.mkEq(x, n) : direction > 0 ? z.mkGe(x, n) : z.mkLe(x, n);
        }

        @Override public String toString() {
            return template.display(direction == 0 ? "==" : direction > 0 ? ">=" : "<=", bound);
        }
    }

    private BoolExpr invariant() {
        var base = z.mkAnd(frame, smt.and(facts.stream().map(f -> f.condition(z, head)).toList()));
        return provedGoals.isEmpty() ? base : z.mkAnd(base, smt.and(provedGoals));
    }

    BoolExpr infer(Domain domain, int rounds, AssertionGoals goals) {
        var result = refine(domain, rounds, goals);
        // Recheck initiation and consecution of the final conjunction,
        // independently of how candidates were selected and simplified.
        boolean inductive = smt.impossible(initial, z.mkNot(result));
        for (var p : back) {
            var post = smt.and(facts.stream().map(f -> f.condition(z, p)).toList());
            if (!provedGoals.isEmpty()) post = z.mkAnd(post, goals.post(smt.and(provedGoals), p));
            inductive &= smt.impossible(result, p.guard(), z.mkNot(post));
        }
        if (!inductive) {
            report.add("  induction check inconclusive, discarding inferred bounds");
            return frame;
        }
        return result;
    }

    private record Failure(BoolExpr goal, State path, Map<Var, BigInteger> point) {}

    private record GoalCheck(List<BoolExpr> learned, Failure failure) {}

    // Drop non-initial candidates, then eliminate non-inductive conjuncts to a
    // fixed point. Removing one assumption can invalidate an earlier proof.
    private GoalCheck checkGoals(AssertionGoals goals, Set<BoolExpr> candidates) {
        var base = invariant();
        var pending = new ArrayList<BoolExpr>();
        for (var g : candidates) {
            if (!smt.impossible(base, z.mkNot(g)) && smt.impossible(initial, z.mkNot(g))) pending.add(g);
        }
        Failure failure = null;
        boolean changed;
        do {
            changed = false;
            var prior = z.mkAnd(base, smt.and(pending));
            for (var it = pending.iterator(); it.hasNext();) {
                var g = it.next();
                for (var p : back) {
                    var status = smt.check(prior, p.guard(), z.mkNot(goals.post(g, p)));
                    if (status == Status.UNSATISFIABLE) continue;
                    if (status == Status.SATISFIABLE && failure == null) {
                        failure = new Failure(g, p, point(smt.model(), head));
                    }
                    it.remove();
                    changed = true;
                    break;
                }
            }
        } while (changed && !pending.isEmpty());
        var learned = new ArrayList<BoolExpr>();
        for (var g : pending) {
            if (!smt.impossible(base, z.mkNot(g))) {
                learned.add(g);
                base = z.mkAnd(base, g);
            }
        }
        return new GoalCheck(learned, failure);
    }

    private Failure tryGoals(AssertionGoals goals) {
        var check = checkGoals(goals, goals.candidates());
        provedGoals.addAll(check.learned);
        return check.failure;
    }

    // Guard atoms are speculative. A failed attempt may produce a witness for
    // a different predicate. Keep the original candidates and witness intact.
    private boolean tryGuards(AssertionGoals goals, Failure failure) {
        var candidates = new LinkedHashSet<>(goals.candidates());
        for (int i = 0; i < GUARD_PASSES && failure != null; i++) {
            int size = candidates.size();
            goals.addGuardCandidates(candidates, failure.path.guard());
            if (candidates.size() == size) break;
            var check = checkGoals(goals, candidates);
            var strengthened = z.mkAnd(invariant(), smt.and(check.learned));
            if (goals.covered(smt, strengthened)) {
                provedGoals.addAll(check.learned);
                report.add("  guard: inductive=" + check.learned.stream().map(goals::display).toList()
                        + ", exits=covered");
                return true;
            }
            failure = check.failure;
        }
        if (candidates.size() > goals.candidates().size()) {
            report.add("  guard: exits=unresolved, retaining original goal");
        }
        return false;
    }

    private boolean covered(AssertionGoals goals) {
        boolean covered = goals.covered(smt, invariant());
        report.add("  assert: inductive=" + provedGoals.stream().map(goals::display).toList()
                + ", exits=" + (covered ? "covered" : "unresolved"));
        return covered;
    }

    private BoolExpr refine(Domain domain, int rounds, AssertionGoals goals) {
        boolean octagon = domain == Domain.OCTAGON;
        fixedBounds(octagon);
        report.add((octagon ? "  octagon: " : "  intervals: ") + facts);
        Failure failure = null;
        if (goals != null) {
            report.add("  assert candidates: " + goals.candidates().stream().map(goals::display).toList());
            failure = tryGoals(goals);
            if (covered(goals) || domain == Domain.ASSERT) return invariant();
        }
        if (octagon || domain == Domain.INTERVAL || rounds == 0 || vars.isEmpty()) return invariant();
        if (goals != null) {
            if (tryGuards(goals, failure)) return invariant();
            var local = new LocalSearch(goals);
            boolean solved = local.run(failure, rounds);
            local.budget.report(report);
            if (solved) return invariant();
        }
        if (vars.size() > GLOBAL_LIMIT) {
            report.add("  global enumeration skipped: " + vars.size() + " loop variables (limit " + GLOBAL_LIMIT + ")");
            return invariant();
        }
        var grammar = new ArrayList<>(unary);
        grammar.addAll(domain == Domain.UNIT ? Template.octagonalPairs(vars) : Template.grammar(vars));
        for (int round = 1; round <= rounds; round++) {
            var before = invariant();
            var paths = back.stream().filter(p -> !smt.impossible(before, p.guard())).toList();
            var search = new Search(before, paths);
            int start = facts.size();
            if (!paths.isEmpty()) search.run(grammar);
            // Eliminate weaker consequences after stronger bounds have been learned.
            for (int i = facts.size() - 1; i >= start; i--) {
                var fact = facts.remove(i);
                if (!smt.impossible(invariant(), z.mkNot(fact.condition(z, head)))) facts.add(i, fact);
            }
            report.add("  round " + round + ": paths=" + paths.size() + "/" + back.size()
                    + ", counterexamples=" + search.counterexamples + ", new=" + facts.subList(start, facts.size()));
            if (facts.size() == start) break;
            if (goals != null) {
                tryGoals(goals);
                if (covered(goals)) break;
            }
        }
        return invariant();
    }

    /** A failed assertion suggests both the variables and a state to exclude. */
    private final class LocalSearch {
        private final AssertionGoals goals;
        private final SearchBudget budget = new SearchBudget(smt);
        private final Map<List<Var>, List<Template>> grammars = new HashMap<>();
        private Map<Var, BigInteger> delta;

        LocalSearch(AssertionGoals goals) {
            this.goals = goals;
        }

        boolean run(Failure failure, int rounds) {
            if (failure == null) return false;
            List<Var> active = List.of();
            while (failure != null && !budget.exhausted()) {
                active = goals.dependencies(List.of(failure.goal, failure.path.guard(),
                        goals.post(failure.goal, failure.path)));
                if (active.isEmpty()) return false;
                var search = new Search(invariant(), back, budget);
                if (!search.block(grammars.computeIfAbsent(active, this::grammar), failure.point)) break;
                report.add("  helper: " + facts.get(facts.size() - 1) + " excludes " + failure.point);
                failure = tryGoals(goals);
                if (covered(goals)) return true;
            }
            if (failure == null || budget.exhausted()) return false;
            var guard = goals.dependencies(List.of(failure.path.guard()));
            return expand(guard.isEmpty() ? active : guard, rounds);
        }

        private List<Template> grammar(List<Var> active) {
            var result = new ArrayList<Template>();
            for (var v : active) result.add(new Template(List.of(v), new int[]{1}));
            if (active.size() <= LOCAL_TRIPLES) {
                result.addAll(Template.grammar(active));
            } else {
                if (delta == null) delta = entryDelta();
                result.addAll(Template.localPairs(active, delta));
            }
            return result;
        }

        private Map<Var, BigInteger> entryDelta() {
            for (var p : back) {
                if (smt.check(initial, p.guard()) == Status.SATISFIABLE) {
                    var model = smt.model();
                    var before = point(model, head);
                    var after = point(model, p);
                    after.replaceAll((v, n) -> n.subtract(before.get(v)));
                    return after;
                }
            }
            return Map.of();
        }

        // A separator may itself need an invariant on the previous values
        // of other variables (e.g. a' = c, b' = d requires c == d).
        private boolean expand(List<Var> seed, int rounds) {
            if (seed.size() > LOCAL_TRIPLES) return false;
            var active = new ArrayList<>(seed);
            for (int i = 0; i < active.size(); i++) {
                var v = active.get(i);
                var deps = goals.dependencies(back.stream().map(p -> p.get(v)).toList());
                for (var dep : deps) {
                    if (!active.contains(dep)) active.add(dep);
                    if (active.size() > LOCAL_TRIPLES) return false;
                }
            }
            // If this is the full loop, the ordinary global pass already
            // covers it. Otherwise try cheap equalities before inequalities.
            if (active.size() == vars.size()) return false;
            var pairs = Template.octagonalPairs(active);
            if (refineSlice(pairs, rounds, true)) return true;
            if (budget.exhausted()) return false;
            return refineSlice(grammars.computeIfAbsent(active, this::grammar), rounds, false);
        }

        private boolean refineSlice(List<Template> grammar, int rounds, boolean equalitiesOnly) {
            for (int i = 0; i < rounds && !budget.exhausted(); i++) {
                int start = facts.size();
                var search = new Search(invariant(), back, budget);
                if (equalitiesOnly) search.equalities(grammar);
                else search.run(grammar);
                if (facts.size() == start) break;
                report.add("  dependencies: new=" + facts.subList(start, facts.size()));
                tryGoals(goals);
                if (covered(goals)) return true;
            }
            return false;
        }
    }

    // Interval and octagonal templates share the same widening/narrowing.
    // A single SMT formula represents the conjunction of all retained bounds.
    private void fixedBounds(boolean octagon) {
        var templates = new ArrayList<>(unary);
        if (octagon) templates.addAll(Template.octagonalPairs(vars));
        for (var t : templates) {
            var bounds = entryBounds.computeIfAbsent(t, this::boundsAtEntry);
            var lo = bounds.lower;
            var hi = bounds.upper;
            if (t.vars().size() == 1 && lo.isPresent() && lo.equals(hi)) {
                entryConstants.put(t.vars().get(0), lo.get());
            }
            lo.ifPresent(n -> facts.add(new Fact(t, 1, n)));
            hi.ifPresent(n -> facts.add(new Fact(t, -1, n)));
        }
        boolean changed;
        do {
            var prior = invariant();
            changed = facts.removeIf(f -> back.stream().anyMatch(p ->
                    !smt.impossible(prior, p.guard(), z.mkNot(f.condition(z, p)))));
        } while (changed);

        // One narrowing pass: the image of a post-fixpoint under a guarded
        // transition may still have a finite bound (e.g. while (x < 10) x++).
        var prior = invariant();
        for (var t : templates) {
            var result = z.mkFreshConst("post", z.getIntSort());
            var images = new ArrayList<BoolExpr>();
            images.add(z.mkAnd(initial, z.mkEq(result, t.apply(z, head))));
            for (var p : back) images.add(z.mkAnd(prior, p.guard(), z.mkEq(result, t.apply(z, p))));
            for (int sign : new int[]{1, -1}) {
                if (facts.stream().anyMatch(f -> f.direction == sign && f.template == t)) continue;
                smt.minimum(smt.or(images), sign > 0 ? result : z.mkUnaryMinus(result))
                        .ifPresent(n -> facts.add(new Fact(t, sign, sign > 0 ? n : n.negate())));
            }
        }
    }

    private Bounds boundsAtEntry(Template t) {
        if (entryConstants.keySet().containsAll(t.vars())) {
            var value = Optional.of(t.evaluate(entryConstants));
            return new Bounds(value, value);
        }
        var x = t.apply(z, head);
        return new Bounds(smt.minimum(initial, x),
                smt.minimum(initial, z.mkUnaryMinus(x)).map(BigInteger::negate));
    }

    private Map<Var, BigInteger> point(Model model, State state) {
        var values = new LinkedHashMap<Var, BigInteger>();
        for (var v : vars) {
            values.put(v, ((IntNum) model.eval(state.get(v), true)).getBigInteger());
        }
        return values;
    }

    /**
     * Each round has a fixed hypothesis (prior). The stronger conjunction
     * known is used only for redundancy checks. A model refutes P precisely
     * when the old state satisfies P and the successor does not.
     */
    private final class Search {
        private final BoolExpr prior;
        private final List<State> paths;
        private final List<Transition> samples = new ArrayList<>();
        private int counterexamples;
        private BoolExpr known;
        private KnownBounds cache;
        private final SearchBudget budget;

        Search(BoolExpr prior, List<State> paths) {
            this(prior, paths, null);
        }

        Search(BoolExpr prior, List<State> paths, SearchBudget budget) {
            this.budget = budget;
            this.prior = prior;
            this.known = prior;
            this.paths = paths;
        }

        // Samples are local to a round. A stronger prior may exclude their
        // starting states, so they must not veto candidates in later rounds.
        private void sample(State path) {
            var model = smt.model();
            samples.add(new Transition(point(model, head), point(model, path)));
        }

        // Try only facts that separate a failed inductive step from all entries.
        // A witness is a search hint, never an assumption in verify().
        boolean block(List<Template> grammar, Map<Var, BigInteger> witness) {
            int start = facts.size();
            for (var t : grammar) {
                if (!budget.visit()) break;
                var b = entryBounds.computeIfAbsent(t, Invariants.this::boundsAtEntry);
                var value = t.evaluate(witness);
                if (b.lower.isPresent() && b.lower.equals(b.upper) && !value.equals(b.lower.get())) {
                    tryEquality(t, b.lower.get());
                }
                if (facts.size() > start) return true;
                if (b.lower.isPresent() && value.compareTo(b.lower.get()) < 0) {
                    searchBounds(t, 1, b.lower.get(), value);
                } else if (b.upper.isPresent() && value.compareTo(b.upper.get()) > 0) {
                    searchBounds(t, -1, b.upper.get(), value);
                }
                if (facts.size() > start) return true;
            }
            return false;
        }

        void run(List<Template> grammar) {
            for (var path : paths) {
                if (smt.check(prior, path.guard()) == Status.SATISFIABLE) sample(path);
            }
            equalities(grammar);
            cache = new KnownBounds(facts);
            for (var t : grammar) {
                if (budget != null && !budget.visit()) return;
                var bounds = entryBounds.get(t);
                bounds.lower.ifPresent(n -> searchBounds(t, 1, n, null));
                bounds.upper.ifPresent(n -> searchBounds(t, -1, n, null));
            }
        }

        // Verify an equality as one predicate, so each side can rely on the other.
        void equalities(List<Template> grammar) {
            for (var t : grammar) {
                if (budget != null && !budget.visit()) return;
                var bounds = entryBounds.computeIfAbsent(t, Invariants.this::boundsAtEntry);
                if (bounds.lower.isPresent() && bounds.lower.equals(bounds.upper)) {
                    tryEquality(t, bounds.lower.get());
                }
            }
        }

        private void tryEquality(Template t, BigInteger value) {
            for (var sample : samples) {
                if (t.evaluate(sample.before).equals(value) && !t.evaluate(sample.after).equals(value)) return;
            }
            verify(new Fact(t, 0, value));
        }

        private void searchBounds(Template t, int direction, BigInteger endpoint, BigInteger exclude) {
            // All candidates include every entry. Keep the exact endpoint even
            // outside the enumeration window. Try the strongest remaining first.
            var floor = cache == null ? null : cache.minimum(t, direction);
            if (floor != null && floor.compareTo(direction > 0 ? endpoint : endpoint.negate()) >= 0) return;
            var candidates = new TreeSet<BigInteger>();
            candidates.add(endpoint);
            for (int c = -CONSTANT_LIMIT; c <= CONSTANT_LIMIT; c++) {
                var bound = BigInteger.valueOf(c);
                boolean includesEntry = direction > 0 ? bound.compareTo(endpoint) <= 0
                        : bound.compareTo(endpoint) >= 0;
                if (floor != null && floor.compareTo(direction > 0 ? bound : bound.negate()) >= 0) continue;
                if (includesEntry && (exclude == null || direction * bound.compareTo(exclude) > 0)) {
                    candidates.add(bound);
                }
            }
            int seen = 0;
            while (!candidates.isEmpty()) {
                if (budget != null && budget.exhausted()) return;
                // A single witnessed step can eliminate a whole interval of
                // constants. Inductiveness itself need not be monotone in c.
                while (seen < samples.size() && !candidates.isEmpty()) {
                    var step = samples.get(seen++);
                    var a = t.evaluate(step.before);
                    var b = t.evaluate(step.after);
                    if (direction > 0 && a.compareTo(b) > 0) {
                        candidates.subSet(b, false, a, true).clear(); // b < c <= a
                    } else if (direction < 0 && a.compareTo(b) < 0) {
                        candidates.subSet(a, true, b, false).clear(); // a <= c < b
                    }
                }
                if (candidates.isEmpty()) return;
                var c = direction > 0 ? candidates.pollLast() : candidates.pollFirst();
                if (verify(new Fact(t, direction, c))) return;
            }
        }

        /** True when known now implies the candidate and every weaker bound. */
        private boolean verify(Fact fact) {
            var condition = fact.condition(z, head);
            if (smt.impossible(known, z.mkNot(condition))) return true;
            for (var path : paths) {
                var status = smt.check(prior, condition, path.guard(), z.mkNot(fact.condition(z, path)));
                if (status == Status.SATISFIABLE) {
                    sample(path);
                    counterexamples++;
                }
                if (status != Status.UNSATISFIABLE) return false;
            }
            facts.add(fact);
            if (cache != null) cache.remember(fact);
            known = z.mkAnd(known, condition);
            return true;
        }
    }
}
