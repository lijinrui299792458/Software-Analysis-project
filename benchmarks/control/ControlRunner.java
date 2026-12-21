package pku.relational;

import com.microsoft.z3.Context;
import pascal.taie.Main;
import pascal.taie.World;
import pascal.taie.ir.IR;
import pascal.taie.ir.stmt.If;
import pascal.taie.language.classes.JMethod;

import java.io.PrintWriter;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Random;
import java.util.regex.Pattern;

public final class ControlRunner {
    private record Config(String name, Domain domain, int rounds) {}
    private static final List<Config> CONFIGS = List.of(
            new Config("Interval", Domain.INTERVAL, 0),
            new Config("Octagon", Domain.OCTAGON, 0),
            new Config("Assert", Domain.ASSERT, 0),
            new Config("Synth1", Domain.SYNTH, 1),
            new Config("Guided1", Domain.GUIDED, 1),
            new Config("Guided2", Domain.GUIDED, 2),
            new Config("Guided3", Domain.GUIDED, 3));

    private static boolean dual(String name) {
        return name.startsWith("entry") || name.equals("badEntry");
    }

    private static void redirect(IR ir, PrintWriter log) {
        String name = ir.getMethod().getName();
        if (!dual(name)) return;
        var branches = ir.getStmts().stream().filter(If.class::isInstance).map(If.class::cast).toList();
        var test = branches.get(1);
        var target = ir.getStmt(test.getIndex() + 2);
        String var = name.endsWith("Scale") || name.equals("badEntry") ? "bytes" : "y";
        if (branches.get(0).getTarget() != test || !target.getDef().orElseThrow().toString().equals(var))
            throw new IllegalStateException(name + ": unexpected IR " + ir.getStmts());
        branches.get(0).setTarget(target);
        log.println(name + " IR after redirection:");
        ir.getStmts().forEach(log::println);
    }

    private static final Pattern CUTS = Pattern.compile("cutpoints=\\[([^]]+)\\], entries=(\\d+)");
    private static void measure(IR ir, Config config, int trial, PrintWriter out, PrintWriter log) {
        var report = new ArrayList<String>();
        long start = System.nanoTime();
        Smt smt;
        try (var z = new Context()) {
            smt = new Smt(z);
            new SymbolicPaths(ir, smt, report).analyze(config.domain(), config.rounds(), false);
        }
        long elapsed = System.nanoTime() - start;
        String name = ir.getMethod().getName();
        if (trial == 1) {
            log.println("## " + name + " " + config.name());
            report.forEach(log::println);
            log.flush();
        }
        var assertions = report.stream().filter(s -> s.startsWith("Assert ")).toList();
        if (assertions.size() != 1 || !assertions.get(0).matches(".*: (PROVED|UNKNOWN)"))
            throw new IllegalStateException(name + " " + report);
        boolean proved = assertions.get(0).endsWith(": PROVED");
        if (proved && name.startsWith("bad")) throw new AssertionError(name + " " + config.name());
        int cuts = 0, entries = 0, regions = 0;
        for (String line : report) {
            var matcher = CUTS.matcher(line);
            if (matcher.find()) {
                regions++;
                cuts += matcher.group(1).split(", ").length;
                entries = Math.max(entries, Integer.parseInt(matcher.group(2)));
            }
        }
        boolean fallback = report.stream().anyMatch(s -> s.contains("interval fallback"));
        if (dual(name) != (entries == 2) || (cuts == 0 && !fallback)
                || (name.startsWith("depth") && cuts != Integer.parseInt(name.substring(5))))
            throw new IllegalStateException(name + " " + report);
        long budgets = report.stream().filter(s -> s.contains("budget exhausted")).count();
        long rounds = report.stream().filter(s -> s.startsWith("  template round ")).count();
        if (trial > 0) {
            out.printf("%d,%s,%s,%s,%d,%d,%d,%d,%d,%d,%d,%d,%d%n", trial, name, config.name(),
                    proved ? "PROVED" : "UNKNOWN", elapsed, smt.queries, smt.unknowns,
                    regions, cuts, entries, rounds, budgets, fallback ? 1 : 0);
            out.flush();
        }
    }

    public static void main(String[] args) throws Exception {
        int warmup = Integer.parseInt(args[0]), repetitions = Integer.parseInt(args[1]);
        Main.buildWorld("-acp", "classes", "--input-classes", "Control");
        var methods = World.get().getClassHierarchy().getClass("Control").getDeclaredMethods()
                .stream().filter(m -> m.isStatic() && !m.isNative() && !m.getName().startsWith("<"))
                .sorted(Comparator.comparing(JMethod::getName)).map(JMethod::getIR).toList();
        System.loadLibrary("z3");
        var random = new Random(20261221L);
        var cases = new ArrayList<>(methods);
        var order = new ArrayList<>(CONFIGS);
        try (var out = new PrintWriter("raw.csv"); var log = new PrintWriter("traces.txt")) {
            for (var ir : cases) redirect(ir, log);
            out.println("trial,method,config,result,elapsed_ns,queries,unknowns,regions,cuts,max_entries,rounds,budgets,fallback");
            for (int trial = 1 - warmup; trial <= repetitions; trial++) {
                Collections.shuffle(cases, random);
                for (var ir : cases) {
                    Collections.shuffle(order, random);
                    for (var config : order) measure(ir, config, trial, out, log);
                    System.err.println("trial " + trial + " " + ir.getMethod().getName());
                }
                if (out.checkError() || log.checkError()) throw new IllegalStateException("Write failed");
            }
        }
    }
}
