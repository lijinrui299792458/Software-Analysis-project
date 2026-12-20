package pku.relational;

import com.microsoft.z3.*;
import pascal.taie.ir.exp.Var;

import java.math.BigInteger;
import java.util.*;

/** Widen single-variable intervals, then synthesize stable linear dimensions. */
final class Invariants {
    private final Smt smt;
    private final Context z;
    private final List<Var> vars;
    private final State head;
    private final BoolExpr initial;
    private final BoolExpr frame;
    private final List<State> back;
    private final List<String> report;
    private final List<Fact> facts = new ArrayList<>();
    private final Map<Var, BigInteger> constants = new HashMap<>();

    Invariants(Smt smt, List<Var> vars, State head, BoolExpr initial,
               BoolExpr frame, List<State> back, List<String> report) {
        this.smt = smt;
        this.z = smt.z;
        this.vars = vars;
        this.head = head;
        this.initial = initial;
        this.frame = frame;
        this.back = back;
        this.report = report;
    }

    private record Fact(Template template, int direction, BigInteger bound) {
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
        return z.mkAnd(frame, smt.and(facts.stream().map(f -> f.condition(z, head)).toList()));
    }

    BoolExpr infer(int rounds) {
        var result = refine(rounds);
        // Recheck initiation and consecution of the final conjunction,
        // independently of how candidates were selected and simplified.
        boolean inductive = smt.impossible(initial, z.mkNot(result));
        for (var p : back) {
            var post = smt.and(facts.stream().map(f -> f.condition(z, p)).toList());
            inductive &= smt.impossible(result, p.guard(), z.mkNot(post));
        }
        if (!inductive) {
            report.add("  induction check inconclusive, discarding inferred bounds");
            return frame;
        }
        return result;
    }

    private BoolExpr refine(int rounds) {
        intervals();
        report.add("  intervals: " + facts);
        if (rounds == 0 || vars.size() < 2) return invariant();
        if (vars.size() > 8) {
            report.add("  synthesis skipped: more than 8 loop variables");
            return invariant();
        }
        var grammar = Template.grammar(vars);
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
        }
        return invariant();
    }

    // Start at the interval hull of all entries. Widen an escaping endpoint
    // to infinity, repeating until the remaining conjunction is inductive.
    private void intervals() {
        for (var v : vars) {
            var t = new Template(List.of(v), new int[]{1});
            var lo = smt.minimum(initial, head.get(v));
            var hi = smt.minimum(initial, z.mkUnaryMinus(head.get(v))).map(BigInteger::negate);
            if (lo.isPresent() && lo.equals(hi)) constants.put(v, lo.get());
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
        for (var v : vars) {
            var result = z.mkFreshConst("post", z.getIntSort());
            var images = new ArrayList<BoolExpr>();
            images.add(z.mkAnd(initial, z.mkEq(result, head.get(v))));
            for (var p : back) images.add(z.mkAnd(prior, p.guard(), z.mkEq(result, p.get(v))));
            for (int sign : new int[]{1, -1}) {
                if (facts.stream().anyMatch(f -> f.direction == sign && f.template.vars().contains(v))) continue;
                var t = new Template(List.of(v), new int[]{1});
                smt.minimum(smt.or(images), sign > 0 ? result : z.mkUnaryMinus(result))
                        .ifPresent(n -> facts.add(new Fact(t, sign, sign > 0 ? n : n.negate())));
            }
        }
    }

    private Optional<BigInteger> endpoint(Template t, int direction) {
        if (constants.keySet().containsAll(t.vars())) {
            var value = BigInteger.ZERO;
            for (int i = 0; i < t.vars().size(); i++) {
                value = value.add(constants.get(t.vars().get(i))
                        .multiply(BigInteger.valueOf(t.coefficients()[i])));
            }
            return Optional.of(value);
        }
        var x = t.apply(z, head);
        return direction > 0 ? smt.minimum(initial, x)
                : smt.minimum(initial, z.mkUnaryMinus(x)).map(BigInteger::negate);
    }

    /** Finite-grammar CEGIS. Samples reject candidates but never certify them.
     * All transition checks in one round use the same snapshot of the domain. */
    private final class Search {
        private final BoolExpr prior;
        private final List<State> paths;
        private final List<Map<Var, BigInteger>> samples = new ArrayList<>();
        private int counterexamples;
        private BoolExpr known;

        Search(BoolExpr prior, List<State> paths) {
            this.prior = prior;
            this.known = prior;
            this.paths = paths;
        }

        private void sample(State path) {
            var model = smt.model();
            var delta = new HashMap<Var, BigInteger>();
            for (var v : vars) {
                var change = z.mkSub(path.get(v), head.get(v));
                delta.put(v, ((IntNum) model.eval(change, true)).getBigInteger());
            }
            samples.add(delta);
        }

        void run(List<Template> grammar) {
            for (var path : paths) {
                if (smt.check(prior, path.guard()) == Status.SATISFIABLE) sample(path);
            }
            for (var t : grammar) tryCandidate(t, 0);
            // Prefer tight directions (zero change on some sample).
            var ordered = new ArrayList<>(grammar);
            ordered.sort(Comparator.comparing(t -> samples.stream().noneMatch(s -> t.sign(s) == 0)));
            for (var t : ordered) {
                tryCandidate(t, 1);
                tryCandidate(t, -1);
            }
        }

        private void tryCandidate(Template t, int direction) {
            for (var sample : samples) {
                int sign = t.sign(sample);
                if (direction == 0 ? sign != 0 : direction * sign < 0) return;
            }
            var bound = endpoint(t, direction == 0 ? 1 : direction);
            if (bound.isEmpty()) return;
            if (direction == 0 && !bound.equals(endpoint(t, -1))) return;
            var fact = new Fact(t, direction, bound.get());
            var condition = fact.condition(z, head);
            if (smt.impossible(known, z.mkNot(condition))) return;
            var old = t.apply(z, head);
            for (var path : paths) {
                var next = t.apply(z, path);
                var violates = direction == 0 ? z.mkNot(z.mkEq(next, old))
                        : direction > 0 ? z.mkLt(next, old) : z.mkGt(next, old);
                var status = smt.check(prior, path.guard(), violates);
                if (status == Status.SATISFIABLE) {
                    sample(path);
                    counterexamples++;
                }
                if (status != Status.UNSATISFIABLE) return;
            }
            facts.add(fact);
            known = z.mkAnd(known, condition);
        }
    }
}
