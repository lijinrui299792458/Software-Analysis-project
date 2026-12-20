package pku.relational;

import com.microsoft.z3.*;

import java.math.BigInteger;
import java.util.Collection;
import java.util.Optional;

/** Only UNSAT discharges a proof obligation. */
final class Smt {
    final Context z;
    private final Solver solver;
    int queries;
    int unknowns;
    private final Params limits;

    Smt(Context z) {
        this.z = z;
        solver = z.mkSolver();
        limits = z.mkParams();
        limits.add("timeout", 2000);
        solver.setParameters(limits);
    }

    BoolExpr and(Collection<BoolExpr> terms) {
        return z.mkAnd(terms.toArray(BoolExpr[]::new));
    }

    BoolExpr or(Collection<BoolExpr> terms) {
        return z.mkOr(terms.toArray(BoolExpr[]::new));
    }

    Status check(BoolExpr... conditions) {
        return count(solver.check(conditions));
    }

    private Status count(Status status) {
        queries++;
        if (status == Status.UNKNOWN) unknowns++;
        return status;
    }

    boolean impossible(BoolExpr... conditions) {
        return check(conditions) == Status.UNSATISFIABLE;
    }

    Model model() {
        return solver.getModel();
    }

    // An unbounded or unknown optimum supplies no invariant. Recheck every
    // finite bound with a separate satisfiability query before trusting it.
    @SuppressWarnings("unchecked")
    Optional<BigInteger> minimum(BoolExpr initial, Expr<IntSort> term) {
        var opt = z.mkOptimize();
        opt.setParameters(limits);
        opt.Add(initial);
        var objective = opt.MkMinimize(term);
        if (count(opt.Check()) == Status.SATISFIABLE && objective.getLower() instanceof IntNum n
                && impossible(initial, z.mkLt(term, n))) {
            return Optional.of(n.getBigInteger());
        }
        return Optional.empty();
    }
}
