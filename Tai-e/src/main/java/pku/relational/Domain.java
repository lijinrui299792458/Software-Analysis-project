package pku.relational;

/** Fixed bounds, enumeration, or induction guided by assertion comparisons. */
enum Domain {
    INTERVAL, OCTAGON, UNIT, SYNTH, ASSERT, GUIDED;

    boolean usesAssertions() {
        return this == ASSERT || this == GUIDED;
    }
}
