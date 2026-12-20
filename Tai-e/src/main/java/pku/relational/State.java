package pku.relational;

import com.microsoft.z3.BoolExpr;
import com.microsoft.z3.Context;
import com.microsoft.z3.Expr;
import com.microsoft.z3.IntSort;
import pascal.taie.ir.exp.Var;

import java.util.HashMap;
import java.util.Map;

record State(Map<Var, Expr<IntSort>> values, BoolExpr guard) {
    Expr<IntSort> get(Var var) {
        var value = values.get(var);
        if (value == null) throw new IllegalArgumentException("Missing value for " + var);
        return value;
    }

    State branch(Context z, BoolExpr test) {
        return new State(new HashMap<>(values), z.mkAnd(guard, test));
    }
}
