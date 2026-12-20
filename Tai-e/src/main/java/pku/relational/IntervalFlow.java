package pku.relational;

import pascal.taie.ir.IR;
import pascal.taie.ir.exp.*;
import pascal.taie.ir.stmt.*;

import java.math.BigInteger;
import java.util.*;

import static java.math.BigInteger.ONE;
import static java.math.BigInteger.ZERO;
import static pku.relational.Interval.*;

/** Forward interval analysis on an arbitrary region. Only propagate to its
 * external successors, leaving the rest of the graph to the caller. */
final class IntervalFlow {
    // Environments are shared between outgoing edges. Missing binding = top,
    // missing environment = unreachable. Never mutate a published environment.
    record Env(Map<Var, Interval> bounds) {
        Interval get(Var v) {
            return bounds.getOrDefault(v, TOP);
        }

        Env with(Var v, Interval value) {
            if (value == null) return null;
            if (value.equals(get(v))) return this;
            var copy = new HashMap<>(bounds);
            if (value.equals(TOP)) copy.remove(v);
            else copy.put(v, value);
            return new Env(copy);
        }

        Env merge(Env other, NavigableSet<BigInteger> thresholds) {
            var result = new HashMap<Var, Interval>();
            bounds.forEach((v, old) -> {
                var joined = old.join(other.get(v));
                if (thresholds != null) joined = old.widen(joined, thresholds);
                if (!joined.equals(TOP)) result.put(v, joined);
            });
            return new Env(result);
        }

        Env filter(ConditionExp c, boolean taken) {
            Var x = c.getOperand1(), y = c.getOperand2();
            var a = get(x);
            var b = get(y);
            var op = c.getOperator();
            if (x == y) {
                boolean holds = switch (op) {
                    case EQ, LE, GE -> true;
                    default -> false;
                };
                return holds == taken ? this : null;
            }
            return switch (op) {
                case EQ, NE -> {
                    if ((op == ConditionExp.Op.EQ) == taken) {
                        var common = a.intersect(b);
                        yield common == null ? null : with(x, common).with(y, common);
                    }
                    if (a.singleton()) yield with(y, b.exclude(a.lo()));
                    if (b.singleton()) yield with(x, a.exclude(b.lo()));
                    yield this;
                }
                case LT -> taken ? less(x, y, ONE) : less(y, x, ZERO);
                case LE -> taken ? less(x, y, ZERO) : less(y, x, ONE);
                case GT -> taken ? less(y, x, ONE) : less(x, y, ZERO);
                case GE -> taken ? less(y, x, ZERO) : less(x, y, ONE);
            };
        }

        // x + gap <= y
        private Env less(Var x, Var y, BigInteger gap) {
            var a = get(x);
            var b = get(y);
            var left = b.hi() == null ? a : a.intersect(new Interval(null, b.hi().subtract(gap)));
            var right = a.lo() == null ? b : b.intersect(new Interval(a.lo().add(gap), null));
            return left == null ? null : with(x, left).with(y, right);
        }
    }

    private final IR ir;
    private final Set<Stmt> region;
    private final NavigableSet<BigInteger> thresholds;
    private final Map<Stmt, Env> inputs = new HashMap<>();
    private final Queue<Stmt> work = new ArrayDeque<>();
    private final Set<Stmt> pending = new HashSet<>();
    private int steps;

    IntervalFlow(IR ir, Set<Stmt> region) {
        this.ir = ir;
        this.region = region;
        this.thresholds = thresholds(ir);
    }

    static NavigableSet<BigInteger> thresholds(IR ir) {
        var thresholds = new TreeSet<BigInteger>();
        thresholds.add(ZERO);
        thresholds.add(ONE);
        for (Stmt s : ir) {
            if (s instanceof AssignLiteral lit && lit.getRValue() instanceof IntLiteral n) {
                var k = BigInteger.valueOf(n.getValue());
                thresholds.add(k.subtract(ONE));
                thresholds.add(k);
                thresholds.add(k.add(ONE));
            }
        }
        return thresholds;
    }

    void seed(Stmt target, Env entry) {
        propagate(null, target, entry);
    }

    Map<Stmt, Env> solve(List<String> report, String reason) {
        while (!work.isEmpty()) {
            var s = work.remove();
            pending.remove(s);
            step(s, inputs.get(s));
            steps++;
        }
        report.add("  " + reason + ", statements=" + region.size() + ", steps=" + steps);
        return inputs;
    }

    private void propagate(Stmt from, Stmt to, Env value) {
        if (value == null) return;
        var old = inputs.get(to);
        // Every directed cycle contains a non-increasing index edge, including
        // self-loops and cycles with no unique dominating header.
        boolean widen = from != null && region.contains(to) && to.getIndex() <= from.getIndex();
        var joined = old == null ? value : old.merge(value, widen ? thresholds : null);
        if (joined.equals(old)) return;
        inputs.put(to, joined);
        if (region.contains(to) && pending.add(to)) work.add(to);
    }

    private void step(Stmt s, Env in) {
        for (var handler : ir.getExceptionEntries()) {
            if (handler.start().getIndex() <= s.getIndex() && s.getIndex() < handler.end().getIndex()) {
                // The interrupted assignment need not have committed.
                propagate(s, handler.handler(), in);
            }
        }
        if (s instanceof If jump) {
            propagate(s, jump.getTarget(), in.filter(jump.getCondition(), true));
            propagate(s, ir.getStmt(s.getIndex() + 1), in.filter(jump.getCondition(), false));
        } else if (s instanceof SwitchStmt jump) {
            var x = jump.getVar();
            var rest = in.get(x);
            for (var arm : jump.getCaseTargets()) {
                var n = BigInteger.valueOf(arm.first());
                propagate(s, arm.second(), in.with(x, in.get(x).intersect(point(n))));
                if (rest != null) rest = rest.exclude(n);
            }
            propagate(s, jump.getDefaultTarget(), in.with(x, rest));
        } else if (s instanceof Goto jump) {
            propagate(s, jump.getTarget(), in);
        } else if (s.canFallThrough()) {
            Env out = in;
            if (s instanceof Invoke call && SymbolicPaths.isAssume(call)) {
                var arg = call.getInvokeExp().getArg(0);
                out = in.with(arg, in.get(arg).intersect(point(ONE)));
            } else if (s.getDef().orElse(null) instanceof Var v) {
                out = in.with(v, evaluate(s, in));
            }
            propagate(s, ir.getStmt(s.getIndex() + 1), out);
        }
    }

    private Interval evaluate(Stmt s, Env in) {
        if (s instanceof AssignLiteral lit && lit.getRValue() instanceof IntLiteral n) {
            return point(BigInteger.valueOf(n.getValue()));
        }
        if (s instanceof Copy copy) return in.get(copy.getRValue());
        if (s instanceof Unary neg && neg.getRValue() instanceof NegExp exp) {
            return in.get(exp.getOperand()).negate();
        }
        if (s instanceof Binary bin && bin.getRValue() instanceof ArithmeticExp exp
                && exp.getType().getName().equals("int")) {
            var a = in.get(exp.getOperand1());
            var b = in.get(exp.getOperand2());
            return switch (exp.getOperator()) {
                case ADD -> a.add(b);
                case SUB -> a.add(b.negate());
                case MUL -> a.multiply(b);
                default -> TOP;
            };
        }
        if (s instanceof LoadField f && SymbolicPaths.isAssertionFlag(f)) return point(ZERO);
        if (s instanceof Invoke call && call.getInvokeExp().getType().getName().equals("boolean")) {
            return BOOL;
        }
        // Unknown definitions (including heap reads) kill old information.
        return TOP;
    }
}
