package pku;

import java.util.Set;
import java.util.TreeSet;

import pascal.taie.World;
import pascal.taie.ir.exp.Var;
import pascal.taie.ir.stmt.New;
import pascal.taie.ir.stmt.Return;
import pascal.taie.language.type.IntType;
import pascal.taie.language.type.ReferenceType;

/** Source locations plus IR indices distinguish definitions on the same line. */
final class StaticReport {
    static String render(CombinedAnalysis analysis) {
        StringBuilder report = new StringBuilder("Entry: ")
                .append(World.get().getMainMethod().getSignature()).append('\n');
        for (var method : analysis.methods) {
            boolean header = false;
            for (var stmt : method.getIR()) {
                var fact = analysis.factAfter(stmt);
                if (fact == null) continue;
                Var variable = stmt instanceof Return ret ? ret.getValue()
                        : stmt.getDef().orElse(null) instanceof Var v ? v : null;
                if (variable == null || (variable.isConst() && !(stmt instanceof Return))) continue;
                String value;
                if (variable.getType() == IntType.INT) {
                    String sign = fact.result2str(variable);
                    value = "sign " + (sign.isEmpty() ? "unknown" : sign);
                } else if (variable.getType() instanceof ReferenceType) {
                    var objects = new TreeSet<>(analysis.points.getOrDefault(variable, Set.of()));
                    value = "points-to " + objects;
                    if (stmt instanceof New site) {
                        value += "  alloc #" + analysis.allocations.get(site) + " " + variable.getType();
                    }
                } else {
                    continue;
                }
                if (!header) {
                    report.append('\n').append(method.getSignature()).append('\n');
                    header = true;
                }
                report.append("  L").append(stmt.getLineNumber()).append(" [").append(stmt.getIndex())
                        .append("] ").append(stmt instanceof Return ? "return " : "")
                        .append(variable.getName()).append("  ").append(value).append('\n');
            }
        }
        return report.toString();
    }
}
