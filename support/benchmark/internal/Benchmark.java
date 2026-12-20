package benchmark.internal;

/** Optional markers read from the IR. No runtime instrumentation is needed. */
public final class Benchmark {
    private Benchmark() {}
    public static void alloc(int id) {}
    public static void testSign(int id, int value) {}
    public static void test(int id, Object reference) {}
    public static void assume(boolean condition) {}
    public static void reach(int id) {}
}
