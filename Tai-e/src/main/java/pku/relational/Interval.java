package pku.relational;

import java.math.BigInteger;
import java.util.NavigableSet;

import static java.math.BigInteger.ONE;
import static java.math.BigInteger.ZERO;

/** A nonempty interval of mathematical integers. Null endpoints denote infinities. */
record Interval(BigInteger lo, BigInteger hi) {
    static final Interval TOP = new Interval(null, null);
    static final Interval BOOL = new Interval(ZERO, ONE);

    static Interval point(BigInteger n) {
        return new Interval(n, n);
    }

    boolean singleton() {
        return lo != null && lo.equals(hi);
    }

    Interval join(Interval other) {
        return new Interval(lo == null || other.lo == null ? null : lo.min(other.lo),
                hi == null || other.hi == null ? null : hi.max(other.hi));
    }

    // Called on the old interval with the already joined successor.
    Interval widen(Interval joined, NavigableSet<BigInteger> thresholds) {
        return new Interval(joined.lo != null && joined.lo.compareTo(lo) < 0
                ? thresholds.floor(joined.lo) : joined.lo,
                joined.hi != null && joined.hi.compareTo(hi) > 0
                        ? thresholds.ceiling(joined.hi) : joined.hi);
    }

    // Null result denotes an infeasible edge.
    Interval intersect(Interval other) {
        var l = lo == null ? other.lo : other.lo == null ? lo : lo.max(other.lo);
        var h = hi == null ? other.hi : other.hi == null ? hi : hi.min(other.hi);
        return l != null && h != null && l.compareTo(h) > 0 ? null : new Interval(l, h);
    }

    Interval exclude(BigInteger n) {
        if (n.equals(lo)) return singleton() ? null : new Interval(n.add(ONE), hi);
        if (n.equals(hi)) return new Interval(lo, n.subtract(ONE));
        return this;
    }

    Interval negate() {
        return new Interval(hi == null ? null : hi.negate(), lo == null ? null : lo.negate());
    }

    Interval add(Interval other) {
        return new Interval(lo == null || other.lo == null ? null : lo.add(other.lo),
                hi == null || other.hi == null ? null : hi.add(other.hi));
    }

    Interval multiply(Interval other) {
        if (singleton()) return other.scale(lo);
        if (other.singleton()) return scale(other.lo);
        if (lo == null || hi == null || other.lo == null || other.hi == null) return TOP;
        return point(lo.multiply(other.lo)).join(point(lo.multiply(other.hi)))
                .join(point(hi.multiply(other.lo))).join(point(hi.multiply(other.hi)));
    }

    private Interval scale(BigInteger n) {
        if (n.signum() == 0) return point(ZERO);
        if (n.signum() < 0) return negate().scale(n.negate());
        return new Interval(lo == null ? null : lo.multiply(n), hi == null ? null : hi.multiply(n));
    }

    @Override
    public String toString() {
        return "[" + (lo == null ? "-inf" : lo) + ", " + (hi == null ? "+inf" : hi) + "]";
    }
}
