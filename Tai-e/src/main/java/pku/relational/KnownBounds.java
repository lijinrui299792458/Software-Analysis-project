package pku.relational;

import pascal.taie.ir.exp.Var;

import java.math.BigInteger;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static java.math.BigInteger.ZERO;

/**
 * Cheap sufficient conditions for redundancy in one enumeration pass.
 * Keys are sparse coefficient vectors for lower bounds, with x == y
 * substituted. Never use these substitutions to rewrite a transition.
 */
final class KnownBounds {
    private final Map<Var, Var> aliases = new HashMap<>();
    private final Map<Map<Var, Integer>, BigInteger> lower = new HashMap<>();

    KnownBounds(List<Invariants.Fact> facts) {
        // Freeze the equivalence classes before inserting any keys.
        for (var fact : facts) {
            var t = fact.template();
            if (fact.direction() == 0 && fact.bound().signum() == 0 && t.vars().size() == 2
                    && t.coefficients()[0] == 1 && t.coefficients()[1] == -1) {
                var x = root(t.vars().get(0));
                var y = root(t.vars().get(1));
                if (x != y) aliases.put(y, x);
            }
        }
        facts.forEach(this::remember);
    }

    private Var root(Var v) {
        while (aliases.containsKey(v)) v = aliases.get(v);
        return v;
    }

    private Map<Var, Integer> key(Template t, int sign) {
        var result = new HashMap<Var, Integer>();
        for (int i = 0; i < t.vars().size(); i++) {
            var v = root(t.vars().get(i));
            if (result.merge(v, sign * t.coefficients()[i], Integer::sum) == 0) result.remove(v);
        }
        return result;
    }

    void remember(Invariants.Fact fact) {
        if (fact.direction() >= 0) lower.merge(key(fact.template(), 1), fact.bound(), BigInteger::max);
        if (fact.direction() <= 0) lower.merge(key(fact.template(), -1), fact.bound().negate(), BigInteger::max);
    }

    /** Lower bound on sign * t, or null when neither a fact nor intervals suffice. */
    BigInteger minimum(Template t, int sign) {
        var vector = key(t, sign);
        var direct = lower.get(vector);
        var sum = ZERO;
        for (var term : vector.entrySet()) {
            int a = term.getValue();
            var value = lower.get(Map.of(term.getKey(), Integer.signum(a)));
            if (value == null) return direct;
            sum = sum.add(value.multiply(BigInteger.valueOf(Math.abs(a))));
        }
        return direct == null ? sum : direct.max(sum);
    }
}
