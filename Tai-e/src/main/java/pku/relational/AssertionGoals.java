package pku.relational;

import com.microsoft.z3.*;
import pascal.taie.ir.exp.Var;

import java.util.*;

/** Speculative exit paths supply hints only. Ordinary execution checks every assertion again. */
final class AssertionGoals {
    private final Context z;
    private final Expr<?>[] symbols;
    private final List<Var> vars;
    private final Map<Expr<?>, Var> written = new HashMap<>();
    private final Map<Expr<?>, String> names = new HashMap<>();
    private final Set<BoolExpr> candidates = new LinkedHashSet<>();
    private final List<BoolExpr> failures = new ArrayList<>();
    private boolean complete = true;

    AssertionGoals(Context z, State head, List<Var> vars) {
        this.z = z;
        this.vars = vars;
        symbols = vars.stream().map(head::get).toArray(Expr<?>[]::new);
        for (var v : vars) written.put(head.get(v), v);
        head.values().forEach((v, expr) -> {
            if (expr.isConst() && !expr.isIntNum()) names.putIfAbsent(expr, v.getName());
        });
    }

    void incomplete() {
        complete = false;
    }

    void failure(BoolExpr guard) {
        failures.add(guard);
    }

    boolean covered(Smt smt, BoolExpr invariant) {
        return complete && !failures.isEmpty()
                && failures.stream().allMatch(g -> smt.impossible(invariant, g));
    }

    // No fresh inputs from a single iteration or the suffix may become
    // loop-invariant symbols. Read-only header parameters may occur.
    private boolean atHead(Expr<?> expr) {
        if (expr.isIntNum()) return true;
        if (expr.isConst()) return names.containsKey(expr);
        return Arrays.stream(expr.getArgs()).allMatch(this::atHead);
    }

    void comparison(BoolExpr test, boolean failureOnTrue) {
        if (!atHead(test)) return;
        add(candidates, failureOnTrue ? negate(test) : test);
    }

    private void add(Set<BoolExpr> into, BoolExpr success) {
        into.add(success);
        if (success.isEq()) {
            // The equality may hold only on exit, while one side is inductive.
            var left = (IntExpr) success.getArgs()[0];
            var right = (IntExpr) success.getArgs()[1];
            into.add(z.mkLe(left, right));
            into.add(z.mkGe(left, right));
        }
    }

    // Try both polarities. The comparison is already expressed in terms of
    // the loop header, including assignments made before the branch.
    void addGuardCandidates(Set<BoolExpr> into, BoolExpr guard) {
        var todo = new ArrayDeque<BoolExpr>();
        var seen = new HashSet<BoolExpr>();
        todo.push(guard);
        while (!todo.isEmpty()) {
            var e = todo.pop();
            if (!seen.add(e)) continue;
            if (e.isAnd() || e.isOr() || e.isNot()) {
                for (var child : e.getArgs()) todo.push((BoolExpr) child);
            } else if ((e.isEq() || e.isLE() || e.isLT() || e.isGE() || e.isGT())
                    && e.getArgs()[0] instanceof IntExpr && atHead(e)) {
                add(into, e);
                add(into, negate(e));
            }
        }
    }

    // Only template selection uses this projection. Verification always uses
    // the complete path formulas, including inputs outside this set.
    List<Var> dependencies(Collection<? extends Expr<?>> terms) {
        var todo = new ArrayDeque<Expr<?>>(terms);
        var seen = new HashSet<Expr<?>>();
        var used = new HashSet<Var>();
        while (!todo.isEmpty()) {
            var e = todo.pop();
            if (!seen.add(e)) continue;
            var v = written.get(e);
            if (v != null) used.add(v);
            else Collections.addAll(todo, e.getArgs());
        }
        return vars.stream().filter(used::contains).toList();
    }

    private BoolExpr negate(BoolExpr test) {
        if (test.isNot()) return (BoolExpr) test.getArgs()[0];
        if (test.isEq()) return z.mkNot(test);
        var a = (IntExpr) test.getArgs()[0];
        var b = (IntExpr) test.getArgs()[1];
        if (test.isLE()) return z.mkGt(a, b);
        if (test.isGE()) return z.mkLt(a, b);
        if (test.isLT()) return z.mkGe(a, b);
        return z.mkLe(a, b);
    }

    Set<BoolExpr> candidates() {
        return Collections.unmodifiableSet(candidates);
    }

    BoolExpr post(BoolExpr predicate, State path) {
        return (BoolExpr) after(predicate, path);
    }

    <S extends Sort> Expr<S> after(Expr<S> expression, State path) {
        var updates = vars.stream().map(path::get).toArray(Expr<?>[]::new);
        return expression.substitute(symbols, updates);
    }

    String display(Expr<?> expr) {
        if (expr.isIntNum() || expr.isConst()) return names.getOrDefault(expr, expr.toString());
        var args = expr.getArgs();
        if (expr.isNot()) return "!(" + display(args[0]) + ")";
        if (expr.isUMinus()) return "-(" + display(args[0]) + ")";
        var op = expr.isEq() ? "==" : expr.getFuncDecl().getName().toString();
        var text = display(args[0]) + " " + op + " " + display(args[1]);
        return expr.isBool() ? text : "(" + text + ")";
    }
}
