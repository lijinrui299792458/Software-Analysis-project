package pku.relational;

import java.util.List;
import java.util.concurrent.TimeUnit;

/** Budget for a bounded search phase. Never interrupts a proof check. */
final class SearchBudget {
    static final int MAX_VISITS = 12_000;
    private static final int MAX_QUERIES = 4_000;
    private static final long MAX_NANOS = TimeUnit.SECONDS.toNanos(10);

    private final Smt smt;
    private final int startQueries;
    private final long startTime = System.nanoTime();
    private int visits;
    private String limit;

    SearchBudget(Smt smt) {
        this.smt = smt;
        startQueries = smt.queries;
    }

    boolean exhausted() {
        if (limit == null) {
            if (visits >= MAX_VISITS) limit = "visits";
            else if (smt.queries - startQueries >= MAX_QUERIES) limit = "queries";
            else if (System.nanoTime() - startTime >= MAX_NANOS) limit = "time";
        }
        return limit != null;
    }

    boolean visit() {
        if (exhausted()) return false;
        visits++;
        return true;
    }

    void report(List<String> report) {
        report(report, "local");
    }

    void report(List<String> report, String label) {
        if (visits != 0 || limit != null) {
            report.add("  " + label + ": visits=" + visits + ", queries=" + (smt.queries - startQueries)
                    + (limit == null ? "" : ", budget exhausted (" + limit + ")"));
        }
    }
}
