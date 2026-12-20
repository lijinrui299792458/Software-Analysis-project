package pku;

import java.util.Map;
import java.util.HashMap;
import java.util.List;
import pascal.taie.ir.exp.Var;
import pascal.taie.ir.exp.ArithmeticExp;
import pascal.taie.ir.exp.ConditionExp;
import pascal.taie.ir.exp.IntLiteral;

public final class SignFact {
    public final Map<Var, Integer> value = new HashMap<>();
    final Map<Object, Integer> heap = new HashMap<>();
    public boolean reachable = true;
    public SignFact (List<Var> vars, int x, boolean r) {
        for (Var var : vars) {
            if(!var.isConst()) value.put(var, x);
        }
        reachable = r;
    }
    private SignFact() {}
    public SignFact copy() {
        SignFact result = new SignFact();
        result.value.putAll(this.value);
        result.heap.putAll(heap);
        result.reachable = this.reachable;
        return result;
    }

    public void copyFrom(SignFact other) {
        if (this == other) {
            return;
        }
        this.heap.clear();
        this.heap.putAll(other.heap);
        this.value.clear();
        this.value.putAll(other.value);
        this.reachable = other.reachable;
    }
    
    private String int2str(int abs) {
        int x = abs | (4 & (abs << 1) & (abs << 2));
        String s = "";
        if ((x & 1) != 0) s += "+";
        if ((x & 2) != 0) s += "-";
        if ((x & 4) != 0) s += "0";
        return s;
    }
    private int union(int x1, int x2) {
        return x1|x2;
    }
    public void unionWith(SignFact fact) {
        if (!fact.reachable) {
            return;
        }
        if (!this.reachable) {
            value.replaceAll((v, s) -> 0);
        }
        fact.heap.forEach((k, v) -> heap.merge(k, v, (a, b) -> a | b));
        this.reachable = true;
        for (Map.Entry<Var, Integer> e : this.value.entrySet()) {
            int x = fact.value.getOrDefault(e.getKey(),  0);
            e.setValue(union(x, e.getValue()));
        }
    }
    private int neg(int x) {
        return (4&x) | (2&(x<<1)) | (1&(x>>1));
    }
    private int plus(int x1, int x2) {
        if (x1 == 0 || x2 == 0) return 0;
        if (x1 == 7 || x2 == 7) return 7;
        int ret = 0;
        ret |= (x1&1) | (x2&1);
        ret |= (x1&2) | (x2&2);
        ret |= (x1&4) & (x2&4);
        ret |= 4 & ((x1 << 2) & (x2 << 1));
        ret |= 4 & ((x1 << 1) & (x2 << 2));
        return ret;
    }
    private int minus(int x1, int x2) {
        return plus(x1, neg(x2));
    }
    private int multi(int x1, int x2) {
        if (x1 == 0 || x2 == 0) return 0;
        int ret = 0;
        ret |= (x1&4) | (x2&4);
        ret |= 1 & ((x1 & x2) | ((x1 >> 1) & (x2 >> 1)));
        ret |= 2 & ((x1 & (x2 << 1)) | (x2 & (x1 << 1)));
        return ret;
    }
    private int div(int x1, int x2) {
        int nonzeroDivisor = x2 & 3;
        if (x1 == 0 || nonzeroDivisor == 0) return 0;
        return multi(x1, nonzeroDivisor) | 4;
    }
    private int mod(int x1, int x2) {
        if (x1 == 0 || (x2 & 3) == 0) return 0;
        return x1 | 4;
    }
    private int litSign(int x) {
        return (x > 0) ? 1 : ((x < 0) ? 2 : 4);
    }
    public int getSign(Var var) {
        if (!(var.getType() instanceof pascal.taie.language.type.PrimitiveType)) return 7;
        if(var.isConst()) {
            int x = ((IntLiteral)var.getConstValue()).getValue();
            return litSign(x);
        }
        else {
            return this.value.get(var);
        }
    }
    private void update(Var var, int s) {
        if(!var.isConst()) {
            this.value.put(var, s);
        }
    }
    @Override
    public boolean equals(Object obj) {
        return obj instanceof SignFact other
                && heap.equals(other.heap) && value.equals(other.value) && reachable == other.reachable;
    }

    @Override
    public int hashCode() {
        return value.hashCode();
    }
    // 过程内分析
    public void copyto(Var tar, Var src) {
        if (this.reachable) {
            update(tar, getSign(src));
        }
    }
    public void putlit(Var v, int lt) {
        if (!this.reachable) {
            return;
        }
        int x = litSign(lt);
        update(v, x);
    }
    public void opvar(Var tar, Var lft, Var rht, ArithmeticExp.Op op) {
        if (!this.reachable) {
            return;
        }
        switch (op) {
            case ADD -> {
                update(tar, plus(getSign(lft), getSign(rht)));
            }
            case SUB -> {
                update(tar, minus(getSign(lft), getSign(rht)));
            }
            case MUL -> {
                update(tar, multi(getSign(lft), getSign(rht)));
            }
            case DIV -> {
                update(tar, div(getSign(lft), getSign(rht)));
            }
            case REM -> {
                update(tar, mod(getSign(lft), getSign(rht)));
            }
        }
    }
    public void negvar(Var tar, Var src) {
        if (!this.reachable) {
            return;
        }
        update(tar, neg(getSign(src)));
    }
    public String result2str(Var v) {
        return int2str(getSign(v));
    }

    public void putabs(Var v, int x) {
        if (!this.reachable) {
            return;
        }
        update(v, x);
    }

    // 条件压缩
    private int gt(int x) {
        if ((x & 2) != 0) return 7;
        if (x == 0) return 0;
        return 1;
    }
    private int lt(int x) {
        return neg(gt(neg(x)));
    }
    private int lim(ConditionExp.Op op, int than) {
        return switch (op) {
            case EQ, NE -> than;
            case LT -> lt(than);
            case GT -> gt(than);
            case LE -> lt(than) | than;
            case GE -> gt(than) | than;
        };
    }
    private ConditionExp.Op flip(ConditionExp.Op op) {
        return switch (op) {
            case EQ -> ConditionExp.Op.NE;
            case NE -> ConditionExp.Op.EQ;
            case LT -> ConditionExp.Op.GE;
            case GT -> ConditionExp.Op.LE;
            case LE -> ConditionExp.Op.GT;
            case GE -> ConditionExp.Op.LT;
        };
    }
    private ConditionExp.Op rev(ConditionExp.Op op) {
        return switch (op) {
            case EQ -> ConditionExp.Op.EQ;
            case NE -> ConditionExp.Op.NE;
            case LT -> ConditionExp.Op.GT;
            case GT -> ConditionExp.Op.LT;
            case LE -> ConditionExp.Op.GE;
            case GE -> ConditionExp.Op.LE;
        };
    }
    public void refine(Boolean b, ConditionExp.Op op, Var vl, Var vr) {
        if (!this.reachable) {
            return;
        }
        if(!b) {
            op = flip(op);
        }
        int v1 = getSign(vl), v2 = getSign(vr);
        int newv1, newv2;
        switch(op) {
            case EQ -> {
                newv1 = v1 & v2;
                newv2 = v1 & v2;
            }
            case NE -> {
                newv2 = (v1 == 4) ? (3 & v2) : v2; 
                newv1 = (v2 == 4) ? (v1 & 3) : v1;
            }
            default -> {
                newv1 = v1 & lim(op, v2);
                newv2 = v2 & lim(rev(op), v1);
            }
        }

        if (newv1 == 0 || newv2 == 0) {
            this.reachable = false;
            value.replaceAll((v, s) -> 0);
            return;
        }

        update(vl, newv1);
        update(vr, newv2);
    }

    // 过程间
    public void call(SignFact fact, List<Var> actual_Var, List<Var> formal_Var) {
        if (!fact.reachable) {
            return;
        }
        this.heap.putAll(fact.heap);
        this.reachable = true;
        if (actual_Var.size() != formal_Var.size()) {
            throw new IllegalArgumentException(
                String.format("Different num of args of caller and callee"));
        }
        for (int i=0; i<formal_Var.size(); i++) {
            update(formal_Var.get(i), fact.getSign(actual_Var.get(i)));
        }
    }
    public void redire(SignFact fact, Var src, Var tar) {
        if (!fact.reachable) {
            return;
        }
        this.reachable = true;
        update(tar, fact.getSign(src));
    }
    public void clear(Var tar) {
        update(tar, 0);
    }
}