package pku;

import java.util.*;
import pascal.taie.World;
import pascal.taie.language.classes.JMethod;
import pascal.taie.ir.exp.*;
import pascal.taie.ir.stmt.*;

/** Alternates the existing solvers; heap identities remain allocation sites. */
public class CombinedAnalysis {
    private final Map<List<Integer>, Integer> innerArrays = new HashMap<>();
    int innerArray(int allocation, int dimension) {
        return innerArrays.computeIfAbsent(List.of(allocation, dimension), k -> -innerArrays.size() - 1);
    }
    final Map<Invoke, Set<JMethod>> targets = new HashMap<>();
    final Map<Var, Set<Integer>> points = new HashMap<>();
    record ContextVar(Var var, Invoke older, Invoke recent) {}
    final Map<ContextVar, Set<Integer>> contextualPoints = new HashMap<>();
    Invoke older, recent;
    private Set<Integer> points(Var var) {
        return contextualPoints.getOrDefault(new ContextVar(var, older, recent), Set.of());
    }
    private Map<Stmt, SignFact> signs = new HashMap<>();
    private Map<Stmt, SignFact> nextSigns = new HashMap<>();
    // Flow-insensitive fallback; CFG facts override it after definite writes.
    private final Map<Object, Integer> heap = new HashMap<>();
    private record Field(int object, Object field) {}
    private record Element(int object, int part) {}

    record ContextStmt(Stmt stmt, Invoke older, Invoke recent) {}
    private Map<ContextStmt, SignFact> contexts = new HashMap<>(), nextContexts = new HashMap<>();
    boolean reachable(Stmt stmt, Invoke older, Invoke recent) {
        return contexts.isEmpty() || contexts.containsKey(new ContextStmt(stmt, older, recent));
    }
    int index(Stmt stmt, Var index, Invoke older, Invoke recent) {
        SignFact fact = contexts.get(new ContextStmt(stmt, older, recent));
        return fact == null ? 5 : fact.getSign(index);
    }
    private Set<Object> locations(FieldAccess access) {
        Set<Object> keys = new HashSet<>();
        Object field = access.getFieldRef().resolve();
        if (access instanceof InstanceFieldAccess instance) {
            for (int id : points(instance.getBase())) keys.add(new Field(id, field));
        } else keys.add(field);
        return keys;
    }
    private Set<Object> locations(ArrayAccess access, SignFact in) {
        Set<Object> keys = new HashSet<>();
        int sign = in.getSign(access.getIndex());
        for (int id : points(access.getBase())) {
            for (int part : new int[]{4, 1}) if ((sign & part) != 0) keys.add(new Element(id, part));
        }
        return keys;
    }
    private void load(Set<Object> keys, Var target, SignFact out) {
        int value = 0;
        for (Object key : keys) value |= out.heap.getOrDefault(key, heap.getOrDefault(key, 4));
        out.putabs(target, value);
    }
    private void store(Set<Object> keys, Var source, SignFact in, SignFact out) {
        int value = in.getSign(source);
        for (Object key : keys) {
            heap.merge(key, value, (a, b) -> a | b);
            if (keys.size() == 1 && !(key instanceof Element element && element.part() == 1)) out.heap.put(key, value);
            else out.heap.merge(key, value | 4, (a, b) -> a | b);
        }
    }
    void collect(Stmt stmt, SignFact fact) {
        if (fact.reachable) nextContexts.computeIfAbsent(new ContextStmt(stmt, older, recent), s -> new SignFact(new ArrayList<>(fact.value.keySet()), 0, false)).unionWith(fact);
        if (fact.reachable) nextSigns.computeIfAbsent(stmt, s -> new SignFact(new ArrayList<>(fact.value.keySet()), 0, false)).unionWith(fact);
    }
    void transfer(Stmt stmt, SignFact in, SignFact out) {
        if (!in.reachable) return;

        if (stmt instanceof New allocation) {
            for (int id : points(allocation.getLValue())) {
                if (allocation.getRValue().getType() instanceof pascal.taie.language.type.ClassType type) {
                    for (var clazz = type.getJClass(); clazz != null; clazz = clazz.getSuperClass())
                        for (var field : clazz.getDeclaredFields())
                            if (!field.isStatic() && field.getType() instanceof pascal.taie.language.type.PrimitiveType)
                                out.heap.put(new Field(id, field), 4);
                } else {
                    out.heap.put(new Element(id, 4), 4);
                    out.heap.put(new Element(id, 1), 4);
                }
            }
        }
        if (stmt instanceof LoadField load && load.getLValue().getType() instanceof pascal.taie.language.type.PrimitiveType)
            load(locations(load.getFieldAccess()), load.getLValue(), out);
        else if (stmt instanceof StoreField store && store.getRValue().getType() instanceof pascal.taie.language.type.PrimitiveType)
            store(locations(store.getFieldAccess()), store.getRValue(), in, out);
        else if (stmt instanceof LoadArray load && load.getLValue().getType() instanceof pascal.taie.language.type.PrimitiveType)
            load(locations(load.getArrayAccess(), in), load.getLValue(), out);
        else if (stmt instanceof StoreArray store && store.getRValue().getType() instanceof pascal.taie.language.type.PrimitiveType)
            store(locations(store.getArrayAccess(), in), store.getRValue(), in, out);
    }
    // Allocate IDs once, independently of worklist order and solver iterations.
    final Map<New, Integer> allocations = new LinkedHashMap<>();
    final List<JMethod> methods = World.get()
            .getClassHierarchy().applicationClasses()
            .filter(c -> !c.getName().equals("benchmark.internal.Benchmark"))
            .flatMap(c -> c.getDeclaredMethods().stream())
            .filter(m -> !m.isAbstract() && !m.isNative())
            .sorted(Comparator.comparing(JMethod::getSignature)).toList();

    private void indexAllocations() {
        Set<Integer> reserved = new HashSet<>();
        for (var method : methods) {
            Integer label = null;
            for (Stmt stmt : method.getIR()) {
                if (stmt instanceof Invoke call && Markers.is(call, "alloc")) {
                    label = Markers.id(call);
                    if (label <= 0 || !reserved.add(label)) {
                        throw new IllegalArgumentException("Expected a unique positive allocation ID: " + label);
                    }
                } else if (stmt instanceof New allocation) {
                    allocations.put(allocation, label);
                    label = null;
                }
            }
        }
        int next = 1;
        for (var site : allocations.entrySet()) {
            if (site.getValue() == null) {
                while (reserved.contains(next)) next++;
                site.setValue(next++);
            }
        }
    }

    SignFact factAfter(Stmt stmt) {
        return signs.get(stmt);
    }

    public CourseResult analyze() {
        indexAllocations();
        CourseResult pointers;
        while (true) {
            Map<ContextVar, Set<Integer>> oldPoints = new HashMap<>(contextualPoints);
            Map<Object, Integer> oldHeap = new HashMap<>(heap);
            targets.clear();
            pointers = new PointerAnalysis(this).analyze();
            nextSigns = new HashMap<>();
            nextContexts = new HashMap<>();
            new SignAnalysis(this).analyze();
            boolean stable = oldPoints.equals(contextualPoints) && oldHeap.equals(heap) && signs.equals(nextSigns) && contexts.equals(nextContexts);
            signs = nextSigns;
            contexts = nextContexts;
            if (stable) break;
        }
        // Replace conservative sign answers with the context-merged query facts.
        for (var method : methods) {
            for (Stmt stmt : method.getIR()) {
                if (stmt instanceof Invoke call && Markers.is(call, "testSign")) {
                    SignFact fact = signs.get(stmt);
                    pointers.sign(Markers.id(call), fact == null ? "" : fact.result2str(call.getInvokeExp().getArg(1)));
                }
            }
        }
        return pointers;
    }
}
