package pku.relational;

import com.microsoft.z3.Context;
import pascal.taie.Main;
import pascal.taie.World;
import pascal.taie.ir.IR;
import pascal.taie.language.classes.JMethod;

import java.io.PrintWriter;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Random;

/** One JVM, pre-built IR, independent solver contexts and shuffled paired trials. */
public final class Runner {
    private record Config(String name, Domain domain, int rounds) {}

    private static final List<Config> CONFIGS = List.of(
            new Config("Interval", Domain.INTERVAL, 0),
            new Config("Octagon", Domain.OCTAGON, 0),
            new Config("Unit1", Domain.UNIT, 1),
            new Config("Synth1", Domain.SYNTH, 1),
            new Config("Synth2", Domain.SYNTH, 2),
            new Config("Synth3", Domain.SYNTH, 3),
            new Config("Assert", Domain.ASSERT, 0),
            new Config("NoGuards", Domain.GUIDED, 3),
            new Config("Guided", Domain.GUIDED, 3));

    private static void measure(IR ir, Config config, int trial, PrintWriter out) {
        var report = new ArrayList<String>();
        long start = System.nanoTime();
        Smt smt;
        try (var z = new Context()) {
            smt = new Smt(z);
            new SymbolicPaths(ir, smt, report).analyze(config.domain(), config.rounds(), config.name().equals("NoGuards"));
        }
        long elapsed = System.nanoTime() - start;

        var assertions = report.stream().filter(s -> s.startsWith("Assert ")).toList();
        String name = ir.getMethod().getName();
        if (assertions.size() != 1 || report.stream().noneMatch(s -> s.startsWith("Loop "))
                || report.stream().anyMatch(s -> s.contains("inconclusive") || s.contains("skipped"))) {
            throw new IllegalStateException(name + " " + config.name() + " " + report);
        }
        boolean proved = assertions.get(0).endsWith(": PROVED");
        if (proved && name.startsWith("bad")) throw new AssertionError(name + " " + config.name());
        long rounds = report.stream().filter(s -> s.startsWith("  round ")).count();
        if (trial > 0) {
            out.printf("%d,%s,%s,%s,%d,%d,%d,%d%n", trial, name, config.name(),
                    proved ? "PROVED" : "UNKNOWN", elapsed, smt.queries, smt.unknowns, rounds);
        }
    }

    public static void main(String[] args) throws Exception {
        int warmup = Integer.parseInt(args[0]);
        int repetitions = Integer.parseInt(args[1]);
        Main.buildWorld("-acp", "classes", "--input-classes", "Loops");
        var methods = World.get().getClassHierarchy().getClass("Loops").getDeclaredMethods()
                .stream().filter(m -> m.isStatic() && !m.isNative() && !m.getName().startsWith("<"))
                .sorted(Comparator.comparing(JMethod::getName)).map(JMethod::getIR).toList();
        if (methods.isEmpty()) throw new IllegalStateException("No benchmarks");
        System.loadLibrary("z3");
        var random = new Random(20261220L);
        var cases = new ArrayList<>(methods);
        var order = new ArrayList<>(CONFIGS);
        try (var out = new PrintWriter(Path.of("raw.csv").toFile())) {
            out.println("trial,method,config,result,elapsed_ns,queries,unknowns,rounds");
            for (int trial = 1 - warmup; trial <= repetitions; trial++) {
                Collections.shuffle(cases, random);
                for (var ir : cases) {
                    Collections.shuffle(order, random);
                    for (var config : order) measure(ir, config, trial, out);
                }
                if (out.checkError()) throw new IllegalStateException("Could not write CSV");
                System.err.println("Finished " + (trial <= 0 ? "warmup" : "trial " + trial));
            }
        }
    }
}
