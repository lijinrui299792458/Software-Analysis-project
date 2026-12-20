package pku.relational;

import com.microsoft.z3.Context;
import pascal.taie.World;
import pascal.taie.analysis.ProgramAnalysis;
import pascal.taie.config.AnalysisConfig;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Locale;
import java.util.Set;

/** Intraprocedural verification over mathematical integers. */
public final class RelationalAnalysis extends ProgramAnalysis<Void> {
    public static final String ID = "pku-rel";

    public RelationalAnalysis(AnalysisConfig config) {
        super(config);
    }

    @Override
    public Void analyze() {
        var world = World.get();
        String name = world.getOptions().getInputClasses().get(0);
        String method = getOptions().getString("method");
        var matches = world.getClassHierarchy().getClass(name).getDeclaredMethods().stream()
                .filter(m -> m.isStatic() && !m.isNative() && m.getName().equals(method)).toList();
        if (matches.size() != 1) {
            throw new IllegalArgumentException("Expected one static method " + name + "." + method);
        }
        var entry = matches.get(0);
        if (entry.getParamTypes().stream().anyMatch(t -> !Set.of("int", "boolean").contains(t.getName()))) {
            throw new IllegalArgumentException("Expected int or boolean parameters: " + entry);
        }
        var domain = Domain.valueOf(getOptions().getString("domain").toUpperCase(Locale.ROOT));
        var ir = entry.getIR();
        if (!ir.getExceptionEntries().isEmpty()) {
            throw new IllegalArgumentException("Exception handlers are unsupported");
        }
        var report = new ArrayList<String>();
        report.add("Entry: " + entry.getSignature());
        report.add("Semantics: mathematical integers, fresh call results, assertions enabled");
        // Load the dependency of libz3java from the same directory as JavaSMT.
        System.loadLibrary("z3");
        try (var context = new Context()) {
            new SymbolicPaths(ir, new Smt(context), report).analyze(
                    domain, getOptions().getInt("rounds"), getOptions().getBoolean("forget-guards"));
            Files.write(world.getOptions().getOutputFile().toPath(), report);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return null;
    }
}
