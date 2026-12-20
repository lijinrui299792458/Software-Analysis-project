package pku.relational;

import com.microsoft.z3.Context;
import com.microsoft.z3.Expr;
import com.microsoft.z3.IntSort;
import pascal.taie.ir.exp.Var;

import java.math.BigInteger;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.StringJoiner;

/** Primitive coefficient vectors with canonical sign. Both bounds are considered. */
record Template(List<Var> vars, int[] coefficients) {
    // Two-sided bounds cover all four sign combinations for each pair.
    static List<Template> octagonalPairs(List<Var> variables) {
        var pairs = new ArrayList<Template>();
        for (int i = 0; i < variables.size(); i++) {
            for (int j = i + 1; j < variables.size(); j++) {
                var vars = List.of(variables.get(i), variables.get(j));
                pairs.add(new Template(vars, new int[]{1, -1}));
                pairs.add(new Template(vars, new int[]{1, 1}));
            }
        }
        return pairs;
    }

    // On wide slices avoid constructing all coefficients for every pair.
    // A single feasible entry step suggests ratios, never proves them.
    static List<Template> localPairs(List<Var> variables, Map<Var, BigInteger> delta) {
        var result = new ArrayList<Template>();
        for (int i = 0; i < variables.size(); i++) {
            for (int j = i + 1; j < variables.size(); j++) {
                if (result.size() >= SearchBudget.MAX_VISITS) return result;
                var x = variables.get(i);
                var y = variables.get(j);
                var pair = List.of(x, y);
                result.add(new Template(pair, new int[]{1, -1}));
                result.add(new Template(pair, new int[]{1, 1}));
                if (delta.isEmpty()) continue;
                var dx = delta.get(x);
                var dy = delta.get(y);
                if (dx.signum() == 0 || dy.signum() == 0 || dx.abs().equals(dy.abs())) continue;
                var divisor = dx.gcd(dy).multiply(BigInteger.valueOf(dy.signum()));
                var a = dy.divide(divisor);
                var b = dx.divide(divisor).negate();
                if (a.compareTo(BigInteger.valueOf(5)) <= 0 && b.abs().compareTo(BigInteger.valueOf(5)) <= 0) {
                    result.add(new Template(pair, new int[]{a.intValueExact(), b.intValueExact()}));
                }
            }
        }
        return result;
    }

    static List<Template> grammar(List<Var> variables) {
        var result = new ArrayList<Template>();
        for (int i = 0; i < variables.size(); i++) {
            for (int j = i + 1; j < variables.size(); j++) {
                var pair = List.of(variables.get(i), variables.get(j));
                for (int a = 1; a <= 5; a++) {
                    for (int b = -5; b <= 5; b++) {
                        if (b == 0) continue;
                        if (gcd(a, Math.abs(b)) == 1) result.add(new Template(pair, new int[]{a, b}));
                        for (int k = j + 1; k < variables.size(); k++) {
                            var triple = List.of(pair.get(0), pair.get(1), variables.get(k));
                            for (int c = -5; c <= 5; c++) {
                                if (c == 0 || a + Math.abs(b) + Math.abs(c) > 7) continue;
                                if (gcd(gcd(a, Math.abs(b)), Math.abs(c)) == 1) {
                                    result.add(new Template(triple, new int[]{a, b, c}));
                                }
                            }
                        }
                    }
                }
            }
        }
        result.sort(Comparator.comparingInt((Template t) -> t.vars.size()).thenComparingInt(Template::cost));
        return result;
    }

    private static int gcd(int a, int b) {
        return b == 0 ? a : gcd(b, a % b);
    }

    private int cost() {
        int cost = 0;
        for (int a : coefficients) cost += Math.abs(a);
        return cost;
    }

    Expr<IntSort> apply(Context z, State state) {
        if (vars.size() == 1 && coefficients[0] == 1) return state.get(vars.get(0));
        Expr<IntSort> sum = z.mkInt(0);
        for (int i = 0; i < vars.size(); i++) {
            sum = z.mkAdd(sum, z.mkMul(z.mkInt(coefficients[i]), state.get(vars.get(i))));
        }
        return sum;
    }

    BigInteger evaluate(Map<Var, BigInteger> point) {
        BigInteger sum = BigInteger.ZERO;
        for (int i = 0; i < vars.size(); i++) {
            sum = sum.add(point.get(vars.get(i)).multiply(BigInteger.valueOf(coefficients[i])));
        }
        return sum;
    }

    String expression() {
        var text = new StringBuilder();
        for (int i = 0; i < vars.size(); i++) {
            int c = coefficients[i];
            if (i > 0) text.append(c < 0 ? " - " : " + ");
            if (Math.abs(c) != 1) text.append(Math.abs(c)).append('*');
            text.append(vars.get(i).getName());
        }
        return text.toString();
    }

    String display(String op, BigInteger bound) {
        var left = new StringJoiner(" + ");
        var right = new StringJoiner(" + ");
        for (int i = 0; i < vars.size(); i++) {
            int a = coefficients[i];
            String factor = Math.abs(a) == 1 ? "" : Math.abs(a) + "*";
            (a > 0 ? left : right).add(factor + vars.get(i).getName());
        }
        if (right.length() == 0) return left + " " + op + " " + bound;
        if (bound.signum() < 0) left.add(bound.negate().toString());
        if (bound.signum() > 0) right.add(bound.toString());
        return left + " " + op + " " + right;
    }
}
