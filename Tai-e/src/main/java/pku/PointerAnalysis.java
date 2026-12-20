package pku;

import java.util.*;
import pascal.taie.World;
import pascal.taie.ir.IR;
import pascal.taie.ir.exp.*;
import pascal.taie.ir.stmt.*;
import pascal.taie.language.classes.*;
import pascal.taie.language.type.*;

/**
 * Points-to-driven call graph; uses the two most recent call sites as context (2-call-site sensitivity).
 * Heap is allocation-site based and shared across access contexts.
 * Explicit allocation markers are optional in the combined analysis.
 */
public class PointerAnalysis {
    private sealed interface PointerKey
            permits VarKey, InstanceFieldKey, StaticFieldKey, ArrayKey {}
    private record VarKey(Var v) implements PointerKey {}
    private record InstanceFieldKey(Integer id, JField field) implements PointerKey {}
    private record StaticFieldKey(JField field) implements PointerKey {}
    private record ArrayKey(Integer id, int part) implements PointerKey {}
    // An IR invocation together with its containing method identifies a call site.
    private record CallSite(JMethod caller, Invoke statement) {}
    // h1 is the older call site; h2 is the most recent call site.
    private record Key(CallSite h1, CallSite h2, JMethod method, PointerKey pkey) {}
    private record MethodKey(CallSite h1, CallSite h2, JMethod method) {}
    private record CollectKey(JMethod method, Var var) {}

    private sealed interface DynamicEdge permits FieldEdge, ArrayEdge, CallEdge {}
    // load=true: heap -> variable; false: variable -> heap.
    private record FieldEdge(Key variable, JField field, boolean load)
            implements DynamicEdge {}
    private record ArrayEdge(Key variable, boolean load, int signs) implements DynamicEdge {}
    private record CallEdge(MethodKey caller, Invoke call) implements DynamicEdge {}
    private record CallKey(MethodKey caller, Invoke call, MethodKey callee) {}

    private static final class Node {
        final PointerFact fact = new PointerFact();
        final Set<Key> successors = new HashSet<>();
        final Set<DynamicEdge> dynamic = new HashSet<>();
    }

    private CombinedAnalysis shared;
    private final Map<Key, Node> nodes = new HashMap<>();
    private final Map<Integer, Integer> allocationLabels = new HashMap<>();
    private final Map<Integer, Type> allocationTypes = new HashMap<>();
    private final Set<MethodKey> scheduledMethods = new HashSet<>();
    private final Set<CallKey> connectedCalls = new HashSet<>();
    private final Deque<Runnable> worklist = new ArrayDeque<>();

    private Node node(Key key) {
        return nodes.computeIfAbsent(key, ignored -> new Node());
    }
    private Key local(MethodKey method, Var var) {
        return new Key(method.h1(), method.h2(), method.method(), new VarKey(var));
    }
    private Key heap(PointerKey pointer) {
        return new Key(null, null, null, pointer);
    }
    private MethodKey calleeContext(MethodKey caller, Invoke call, JMethod target) {
        CallSite site = new CallSite(caller.method(), call);
        return new MethodKey(caller.h2(), site, target);
    }
    private boolean reachable(MethodKey context, Stmt stmt) {
        return shared == null || shared.reachable(stmt, context.h1() == null ? null : context.h1().statement(), context.h2() == null ? null : context.h2().statement());
    }
    private boolean reference(Var var) {
        return var != null && var.getType() instanceof ReferenceType;
    }
    // New static edges propagate facts already present at the source.
    private void addEdge(Key source, Key target) {
        Node from = node(source);
        node(target);
        if (from.successors.add(target)) {
            enqueue(target, from.fact);
        }
    }
    private void enqueue(Key target, Collection<Integer> values) {
        PointerFact fact = new PointerFact();
        for (Integer id : values) fact.add(id);
        enqueue(target, fact);
    }
    private void enqueue(Key target, PointerFact fact) {
        if (fact.vset.isEmpty()) return;
        // Snapshot prevents queued propagation from aliasing mutable node facts.
        PointerFact snapshot = fact.copy();
        worklist.addLast(() -> propagate(target, snapshot));
    }
    private void propagate(Key key, PointerFact incoming) {
        Node current = node(key);
        PointerFact delta = incoming.copy();
        delta.vset.removeAll(current.fact.vset);
        if (delta.vset.isEmpty()) return;
        current.fact.union(delta);
        for (Key target : new ArrayList<>(current.successors)) {
            enqueue(target, delta);
        }
        for (DynamicEdge edge : new ArrayList<>(current.dynamic)) {
            for (int id : delta.vset) activate(key, edge, id);
        }
    }
    // New dynamic constraints also consume existing receiver facts.
    private void addDynamic(Key base, DynamicEdge edge) {
        Node current = node(base);
        if (current.dynamic.add(edge)) {
            for (int id : current.fact.copy().vset) {
                worklist.addLast(() -> activate(base, edge, id));
            }
        }
    }
    private void activate(Key base, DynamicEdge edge, int id) {
        if (edge instanceof FieldEdge field) {
            Key fieldKey = heap(new InstanceFieldKey(id, field.field()));
            if (field.load()) addEdge(fieldKey, field.variable());
            else addEdge(field.variable(), fieldKey);
        } else if (edge instanceof ArrayEdge array) {
            for (int part : new int[]{4, 1}) {
                if ((array.signs() & part) == 0) continue;
                Key arrayKey = heap(new ArrayKey(id, part));
                if (array.load()) addEdge(arrayKey, array.variable());
                else addEdge(array.variable(), arrayKey);
            }
        } else if (edge instanceof CallEdge call) {
            Type type = allocationTypes.get(id);
            if (type == null) {
                throw new IllegalStateException("Missing allocation type: " + id);
            }
            JClass receiverClass;
            if (type instanceof ClassType clazz) {
                receiverClass = clazz.getJClass();
            } else if (type instanceof ArrayType) {
                receiverClass = World.get().getClassHierarchy()
                        .getClass("java.lang.Object");
            } else {
                throw new IllegalStateException("Invalid receiver type: " + type);
            }
            JMethod target = findImplementation(receiverClass,
                    call.call().getMethodRef().getSubsignature());
            if (target == null) {
                throw new IllegalStateException("Cannot dispatch: " + call.call()
                        + ", receiver type: " + type);
            }
            MethodKey callee = connect(call.caller(), call.call(), target);
            // Only this triggering object enters this target's this variable.
            // Do this even if the call edge was connected previously.
            if (callee != null) {
                enqueue(local(callee, target.getIR().getThis()), Set.of(id));
            }
        }
    }
    private JMethod findImplementation(JClass clazz, Subsignature sig) {
        for (JClass current = clazz; current != null;
                current = current.getSuperClass()) {
            JMethod method = current.getDeclaredMethod(sig);
            if (method != null && !method.isAbstract()) return method;
        }
        return null;
    }

    // Connect parameters and returns once for each caller/call/callee context.
    private MethodKey connect(MethodKey caller, Invoke call, JMethod target) {
        if (!target.getDeclaringClass().isApplication()) return null;
        if (target.isAbstract()) {
            throw new IllegalStateException("Abstract target: " + target);
        }
        if (target.isNative()) {
            throw new UnsupportedOperationException(
                    "Native method needs a summary: " + target);
        }
        MethodKey callee = calleeContext(caller, call, target);
        if (shared != null) shared.targets.computeIfAbsent(call, x -> new HashSet<>()).add(target);
        if (connectedCalls.add(new CallKey(caller, call, callee))) {
            IR ir = target.getIR();
            InvokeExp exp = call.getInvokeExp();
            for (int i = 0; i < exp.getArgs().size(); i++) {
                Var param = ir.getParam(i);
                if (reference(param)) {
                    addEdge(local(caller, exp.getArg(i)), local(callee, param));
                }
            }
            Var result = call.getResult();
            if (reference(result)) {
                for (Stmt stmt : ir.getStmts()) {
                    if (stmt instanceof Return ret && reachable(callee, stmt) && reference(ret.getValue())) {
                        Var returned = ret.getValue();
                        addEdge(local(callee, returned), local(caller, result));
                    }
                }
            }
            scheduleMethod(callee);
        }
        return callee;
    }
    private void processCall(MethodKey caller, Invoke call) {
        if (call.isDynamic() || Markers.isMarker(call)) return;
        if (call.isStatic() || call.isSpecial()) {
            JMethod target = call.getMethodRef().resolve();
            MethodKey callee = connect(caller, call, target);
            if (callee != null && !target.isStatic()) {
                Var base = ((InvokeInstanceExp) call.getInvokeExp()).getBase();
                addEdge(local(caller, base), local(callee, target.getIR().getThis()));
            }
        } else if (call.isVirtual() || call.isInterface()) {
            Var base = ((InvokeInstanceExp) call.getInvokeExp()).getBase();
            addDynamic(local(caller, base), new CallEdge(caller, call));
        } else {
            throw new UnsupportedOperationException("Unsupported call: " + call);
        }
    }

    private void scheduleMethod(MethodKey method) {
        if (scheduledMethods.add(method)) {
            worklist.addLast(() -> buildMethod(method));
        }
    }
    private void buildMethod(MethodKey context) {
        IR ir = context.method().getIR();
        // A marker is consumed only by the next New in this method.
        Integer pendingAllocation = null;
        for (Stmt stmt : ir.getStmts()) {
            if (shared != null && !reachable(context, stmt) && !(stmt instanceof New)
                    && !(stmt instanceof Invoke c && Markers.isMarker(c))) continue;
            if (stmt instanceof Invoke call) {
                if (Markers.isMarker(call)) {
                    if (shared == null && Markers.is(call, "alloc")) pendingAllocation = Markers.id(call);
                } else {
                    processCall(context, call);
                }
            } else if (stmt instanceof New allocation) {
                if (shared != null) pendingAllocation = shared.allocations.get(allocation);
                if (pendingAllocation == null) {
                    throw new IllegalStateException(
                            "New has no Benchmark.alloc marker: "
                            + context.method() + ": " + stmt);
                }
                int id = pendingAllocation;
                pendingAllocation = null;
                if (shared != null && !reachable(context, stmt)) continue;
                Type type = allocation.getRValue().getType();
                Type previous = allocationTypes.putIfAbsent(id, type);
                if (previous != null && !previous.equals(type)) {
                    throw new IllegalStateException("Allocation ID reused: " + id);
                }
                enqueue(local(context, allocation.getLValue()), Set.of(id));
                if (shared != null && allocation.getRValue() instanceof NewMultiArray multi) {
                    int parent = id;
                    Type element = type;
                    for (int dimension = 1; dimension < multi.getLengthCount(); dimension++) {
                        int child = shared.innerArray(id, dimension);
                        element = ((ArrayType) element).elementType();
                        allocationTypes.put(child, element);
                        allocationLabels.put(child, id);
                        for (int part : new int[]{4, 1}) enqueue(heap(new ArrayKey(parent, part)), Set.of(child));
                        parent = child;
                    }
                }
            } else if (stmt instanceof Copy copy) {
                if (reference(copy.getLValue())) {
                    addEdge(local(context, copy.getRValue()),
                            local(context, copy.getLValue()));
                }
            } else if (stmt instanceof Cast cast) {
                // Conservative copy: no runtime-type filtering at the cast.
                if (reference(cast.getLValue())) {
                    addEdge(local(context, cast.getRValue().getValue()),
                            local(context, cast.getLValue()));
                }
            } else if (stmt instanceof StoreField store) {
                JField field = store.getFieldRef().resolve();
                if (!(field.getType() instanceof ReferenceType)) continue;
                Key value = local(context, store.getRValue());
                if (store.isStatic()) {
                    addEdge(value, heap(new StaticFieldKey(field)));
                } else {
                    Var base = ((InstanceFieldAccess) store.getFieldAccess()).getBase();
                    addDynamic(local(context, base), new FieldEdge(value, field, false));
                }
            } else if (stmt instanceof LoadField load) {
                JField field = load.getFieldRef().resolve();
                if (!(field.getType() instanceof ReferenceType)) continue;
                Key value = local(context, load.getLValue());
                if (load.isStatic()) {
                    addEdge(heap(new StaticFieldKey(field)), value);
                } else {
                    Var base = ((InstanceFieldAccess) load.getFieldAccess()).getBase();
                    addDynamic(local(context, base), new FieldEdge(value, field, true));
                }
            } else if (stmt instanceof StoreArray store) {
                if (!reference(store.getRValue())) continue;
                addDynamic(local(context, store.getArrayAccess().getBase()),
                        new ArrayEdge(local(context, store.getRValue()), false, shared == null ? 5 : shared.index(stmt, store.getArrayAccess().getIndex(), context.h1() == null ? null : context.h1().statement(), context.h2() == null ? null : context.h2().statement())));
            } else if (stmt instanceof LoadArray load) {
                if (!reference(load.getLValue())) continue;
                addDynamic(local(context, load.getArrayAccess().getBase()),
                        new ArrayEdge(local(context, load.getLValue()), true, shared == null ? 5 : shared.index(stmt, load.getArrayAccess().getIndex(), context.h1() == null ? null : context.h1().statement(), context.h2() == null ? null : context.h2().statement())));
            }
        }
    }

    public PointerAnalysis() {
        scheduleMethod(new MethodKey(null, null, World.get().getMainMethod()));
    }
    public PointerAnalysis(CombinedAnalysis shared) {
        this();
        this.shared = shared;
    }
    public CourseResult analyze() {
        while (!worklist.isEmpty()) worklist.removeFirst().run();
        Map<CollectKey, PointerFact> collected = new HashMap<>();
        nodes.forEach((key, value) -> {
            if (key.pkey() instanceof VarKey variable) {
                collected.computeIfAbsent(new CollectKey(key.method(), variable.v()),
                        ignored -> new PointerFact()).union(value.fact);
            }
        });
        if (shared != null) {
            shared.points.clear();
            shared.contextualPoints.clear();
            nodes.forEach((k, v) -> {
                if (k.pkey() instanceof VarKey variable) shared.contextualPoints.put(
                    new CombinedAnalysis.ContextVar(variable.v(), k.h1() == null ? null : k.h1().statement(), k.h2() == null ? null : k.h2().statement()), new HashSet<>(v.fact.vset));
            });
            // Report multi-dimensional arrays under their source allocation site.
            collected.forEach((k, v) -> {
                var labels = shared.points.computeIfAbsent(k.var(), x -> new HashSet<>());
                for (int id : v.vset) labels.add(allocationLabels.getOrDefault(id, id));
            });
        }
        CourseResult result = new CourseResult();
        World.get().getClassHierarchy().applicationClasses().forEach(clazz -> {
            if (clazz.getName().equals("benchmark.internal.Benchmark")) return;
            for (JMethod method : clazz.getDeclaredMethods()) {
                if (method.isAbstract() || method.isNative()) continue;
                for (Stmt stmt : method.getIR().getStmts()) {
                    if (!(stmt instanceof Invoke call) || !Markers.isMarker(call)) continue;
                    String name = call.getMethodRef().getName();
                    if (!name.equals("test") && !name.equals("testSign")) continue;
                    InvokeExp exp = call.getInvokeExp();
                    int id = Markers.id(call);
                    if (name.equals("testSign")) {
                        result.sign(id, "+-0");
                    } else {
                        PointerFact fact = collected.get(new CollectKey(method, exp.getArg(1)));
                        result.pointsTo(id, fact == null
                                ? new TreeSet<Integer>() : fact.vset.stream().map(object -> allocationLabels.getOrDefault(object, object)).toList());
                    }
                }
            }
        });
        return result;
    }
}
