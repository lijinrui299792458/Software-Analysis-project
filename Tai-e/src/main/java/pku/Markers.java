package pku;

import pascal.taie.ir.exp.IntLiteral;
import pascal.taie.ir.stmt.Invoke;

/** Optional queries shared by the static and symbolic analyses. */
final class Markers {
    static boolean isMarker(Invoke call) {
        return call.isStatic() && call.getMethodRef().getDeclaringClass()
                .getName().equals("benchmark.internal.Benchmark");
    }

    static boolean is(Invoke call, String name) {
        return isMarker(call) && call.getMethodRef().getName().equals(name);
    }

    static int id(Invoke call) {
        var arg = call.getInvokeExp().getArg(0);
        if (arg.isConst() && arg.getConstValue() instanceof IntLiteral literal) {
            return literal.getValue();
        }
        throw new IllegalArgumentException("Marker ID must be an integer constant: " + call);
    }
}
