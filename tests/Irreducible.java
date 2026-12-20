package pku.relational;

import com.microsoft.z3.Context;
import pascal.taie.Main;
import pascal.taie.World;
import pascal.taie.ir.stmt.If;

import java.util.ArrayList;

/** javac normally emits reducible loops. Redirect the direct branch in
 * Cases.irreducible past the loop test and x++.
 * The header needs y=x, the second entry needs y=x-1.
 * The two entries can now exit with x=4 and x=6, respectively. */
public class Irreducible {
    public static void main(String[] args) {
        Main.buildWorld("-acp", args[0], "--input-classes", "Cases");
        var ir = World.get().getClassHierarchy().getClass("Cases")
                .getDeclaredMethod("irreducible").getIR();
        var branches = ir.getStmts().stream().filter(If.class::isInstance).map(If.class::cast).toList();
        branches.get(0).setTarget(ir.getStmt(branches.get(1).getIndex() + 2));

        System.loadLibrary("z3");
        try (var context = new Context()) {
            var report = new ArrayList<String>();
            new SymbolicPaths(ir, new Smt(context), report).analyze(Domain.GUIDED, 3, false);
            report.forEach(System.out::println);
        }
    }
}
