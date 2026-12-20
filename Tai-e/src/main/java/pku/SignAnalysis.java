package pku;

import java.util.Set;
import java.util.Map;
import java.util.TreeSet;

import java.util.TreeMap;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.ArrayList;

import pascal.taie.World;
import pascal.taie.ir.IR;
import pascal.taie.ir.exp.*;
import pascal.taie.ir.stmt.*;
import pascal.taie.language.classes.JMethod;

public class SignAnalysis {
    private CombinedAnalysis shared;
    public SignAnalysis() {}
    public SignAnalysis(CombinedAnalysis shared) { this.shared = shared; }
    private record Position(Integer method, Integer index) {}
    private record Stack(Position first, Position second, Position third) {};
    private record Key(Position pos, Stack stack) {};
    private record MethodKey(Integer method, Stack stack) {};

    private MethodKey update_key(Key key, Integer call_method) {
        return new MethodKey(call_method, new Stack(key.pos(), key.stack().first(), key.stack().second()));
    }

    private class CourseCFG {
        private List<JMethod> methods;
        private Map<JMethod, Integer> methodIndices;
        public JMethod getMethod(Integer index) {
            return methods.get(index);
        }
        public Integer getIndex(JMethod method) {
            return methodIndices.get(method);
        }

        public class CFGNode {
            public Set<CFGEdge> in_edge, out_edge;
            public Key key;
            public CFGNode (Key key) {
                this.in_edge = new HashSet<>();
                this.out_edge = new HashSet<>();
                this.key = key;
            }
            public void add_In(CFGEdge e) {
                in_edge.add(e);
            }
            public void add_Out(CFGEdge e) {
                out_edge.add(e);
            }
        }
        public class CFGEdge {
            public Key target, source;
            public enum Kind {
                ENTRY,
                DEFAULT,
                GOTO,
                IF_TRUE,
                IF_FALSE,
                RETURN,
                CALL,
            }
            private Kind kind;
            public CFGEdge (Key src, Key tar, Kind kind) {
                this.target = tar;
                this.source = src;
                this.kind = kind;
            }
            public Kind getKind() {
                return kind;
            }
        }
        public Map<Key, CFGNode> nodes;
        public CFGNode getNode(Key key) {
            return nodes.get(key);
        }
        public Stmt get_stmt(Key key) {
            IR ir = getMethod(key.pos().method()).getIR();
            Integer id = key.pos().index();
            if (id.equals(0) || id > ir.getStmts().size()) {
                throw new IndexOutOfBoundsException(String.format("Get the stmt of entry or exit"));
            }
            return ir.getStmt((id > 0 ? id : (-id)) - 1);
        }
        public void add_edge(Key srcKey, Key tarKey, CFGEdge.Kind kind) {
            CFGEdge e = new CFGEdge(srcKey, tarKey, kind);
            CFGNode srcNode = getNode(srcKey), tarNode = getNode(tarKey);
            if(srcNode == null ||  tarNode == null) {
                throw new NullPointerException(
                    String.format("No such CFGNode"));
            }
            srcNode.add_Out(e);
            tarNode.add_In(e);
        }
        private JMethod applicationTarget(Invoke call) {
            if (call.isDynamic() || Markers.isMarker(call)) return null;
            JMethod target = call.getMethodRef().resolve();
            return getIndex(target) == null || target.isAbstract() || target.isNative() ? null : target;
        }

        public CourseCFG(JMethod mainMethod) {
            this.methods = new ArrayList<>();
            this.methodIndices = new HashMap<>();

            this.methods.add(null);

            World.get()
                    .getClassHierarchy()
                    .applicationClasses()
                    .forEach(c -> {
                        for (JMethod method : c.getDeclaredMethods()) {
                            if (!this.methodIndices.containsKey(method)) {
                                int index = this.methods.size();
                                this.methods.add(method);
                                this.methodIndices.put(method, index);
                            }
                        }
                    });
            
            this.nodes = new HashMap<> ();

            HashSet<MethodKey> todo = new HashSet<> ();

            Integer mainInteger = getIndex(World.get().getMainMethod());
            Position emptyPosition = new Position(0, 0);
            Stack emptyStack = new Stack(emptyPosition, emptyPosition, emptyPosition);

            todo.add(new MethodKey(mainInteger, emptyStack));
            while(!todo.isEmpty()) {
                MethodKey currMethodKey = todo.iterator().next();
                todo.remove(currMethodKey);
                Integer mindex = currMethodKey.method();
                JMethod method = getMethod(mindex);
                Stack stack = currMethodKey.stack();
                IR ir = method.getIR();
                Key entryKey = new Key(new Position(mindex, 0), stack);
                if (!this.nodes.containsKey(entryKey)) {
                    this.nodes.put(entryKey, new CFGNode(entryKey));
                }
                for(Stmt stmt : ir.getStmts()) {
                    int id = ir.getIndex(stmt) + 1;
                    Key key = new Key(new Position(mindex, id), stack);
                    if (!this.nodes.containsKey(key)) {
                        this.nodes.put(key, new CFGNode(key));
                    }
                    if (stmt instanceof Invoke call) {
                        JMethod callMethod = applicationTarget(call);
                        if (callMethod == null) continue;
                        Integer callindex = getIndex(callMethod);
                        MethodKey newMethodKey = update_key(key, callindex);
                        Key newKey = new Key(new Position(callindex, 0), newMethodKey.stack());
                        if (!this.nodes.containsKey(newKey))todo.add(newMethodKey);
                        Key resume = new Key(new Position(mindex, -id), stack);
                        if (!this.nodes.containsKey(resume)) {
                        this.nodes.put(resume, new CFGNode(resume));
                    }
                    }
                }
            }
            Key exitKey = new Key(new Position(mainInteger, World.get().getMainMethod().getIR().getStmts().size() + 1), emptyStack);
            if (!this.nodes.containsKey(exitKey)) {
                this.nodes.put(exitKey, new CFGNode(exitKey));
            }

            this.nodes.forEach((Key key, CFGNode node) -> {
                Position pos = key.pos();
                Integer mindex = pos.method();
                Integer index = pos.index();
                Stack stack = key.stack();
                JMethod method = getMethod(mindex);
                IR ir = method.getIR();

                if (index.equals(0)) {
                    // Entry
                    add_edge(key, new Key(new Position(mindex, 1), 
                        stack), CFGEdge.Kind.DEFAULT);
                } else if (index > 0 && index <= ir.getStmts().size()){
                    Stmt curr = get_stmt(key);
                    if (curr instanceof Goto) {
                        add_edge(key, new Key(new Position(mindex, ((Goto)curr).getTarget().getIndex() + 1),
                            stack), CFGEdge.Kind.GOTO);
                    } else if (curr instanceof If) {
                        add_edge(key, new Key(new Position(mindex, ((If) curr).getTarget().getIndex() + 1),
                            stack), CFGEdge.Kind.IF_TRUE);
                        add_edge(key, new Key(new Position(mindex, index + 1),
                            stack), CFGEdge.Kind.IF_FALSE);
                    } else if (curr instanceof Return) {
                        if (mindex.equals(mainInteger) && stack.equals(emptyStack)) {
                            add_edge(key, new Key(new Position(mindex, ir.getStmts().size() + 1), 
                                stack), CFGEdge.Kind.RETURN);
                        }
                    } else if (curr instanceof Invoke call) {
                        JMethod cmethod = applicationTarget(call);
                        if (cmethod == null) {
                            add_edge(key, new Key(new Position(mindex, index + 1), 
                                stack), CFGEdge.Kind.DEFAULT);
                        } else {
                            add_edge(key, new Key(new Position(mindex, -index),
                                stack), CFGEdge.Kind.DEFAULT);
                            Integer callid = getIndex(cmethod);
                            Stack nstack = update_key(key, callid).stack();
                            add_edge(key, new Key(new Position(callid, 0),
                                nstack), CFGEdge.Kind.CALL);
                            IR cir = cmethod.getIR();
                            for(Stmt stmt : cir.getStmts()) {
                                if (stmt instanceof Return) {
                                    add_edge(new Key(new Position(callid, stmt.getIndex() + 1), nstack), 
                                        new Key(new Position(mindex, -index), stack), CFGEdge.Kind.RETURN);
                                }
                            }
                        }
                    } else {
                        add_edge(key, new Key(new Position(mindex, index + 1), 
                            stack), CFGEdge.Kind.DEFAULT);
                    }
                } else if (index < 0) {
                    add_edge(key, new Key(new Position(mindex, -index + 1), 
                        stack), CFGEdge.Kind.DEFAULT);
                } 
            });
        }
    }

    private boolean transfer(Key key, SignFact in, SignFact out, CourseCFG cfg) {
        Position pos = key.pos();
        IR ir = cfg.getMethod(pos.method()).getIR();
        SignFact nfact = in.copy();
        if (pos.index() != 0 && pos.index() <= ir.getStmts().size()) {
            Stmt stmt = cfg.get_stmt(key);
            if (stmt instanceof Copy copy) {
                Var lhs = copy.getLValue();
                Var rhs = copy.getRValue();
                nfact.copyto(lhs, rhs);
            } else if (stmt instanceof AssignLiteral aslt) {
                Var lhs = aslt.getLValue();
                Literal rhs = aslt.getRValue(); 
                if (rhs instanceof IntLiteral lt) {
                    int x = lt.getValue();
                    nfact.putlit(lhs, x);
                }
            } else if (stmt instanceof Binary bis) {
                Var lhs = bis.getLValue();
                BinaryExp rhs = bis.getRValue();
                Var left = rhs.getOperand1();
                Var right = rhs.getOperand2();
                if (rhs instanceof ArithmeticExp arith) {
                    nfact.opvar(lhs, left, right, arith.getOperator());
                }
            } else if (stmt instanceof Unary un) {
                Var lhs = un.getLValue();
                UnaryExp rhs = un.getRValue();
                Var rv = rhs.getOperand();
                if (rhs instanceof NegExp) {
                    nfact.negvar(lhs, rv);
                } else if (rhs instanceof ArrayLengthExp) {
                    nfact.putabs(lhs, 5);
                }
            }
        }
        if (shared != null && pos.index() > 0 && pos.index() <= ir.getStmts().size()) {
            shared.recent = key.stack().first().method() == 0 ? null : (Invoke) cfg.getMethod(key.stack().first().method()).getIR().getStmt(key.stack().first().index() - 1);
            shared.older = key.stack().second().method() == 0 ? null : (Invoke) cfg.getMethod(key.stack().second().method()).getIR().getStmt(key.stack().second().index() - 1);
            shared.transfer(cfg.get_stmt(key), in, nfact);
        }
        boolean changed = !nfact.equals(out);
        out.copyFrom(nfact);
        return changed;
    }

    public CourseResult analyze() {
        HashMap<Position, HashMap<Stack, SignFact>> out = new HashMap<>();
        CourseCFG cfg = new CourseCFG(World.get().getMainMethod());

        // 初始化 out
        cfg.nodes.forEach((key, node) -> {
            Position pos = key.pos();
            Stack stack = key.stack();
            IR ir = cfg.getMethod(pos.method()).getIR();
            if (!out.containsKey(pos)) {
                out.put(pos, new HashMap<>());
            }
            SignFact fact = new SignFact(ir.getVars(), 0, false);
            out.get(pos).put(stack, fact);
        });

        Integer mainInteger = cfg.getIndex(World.get().getMainMethod());
        Position emptyPosition = new Position(0, 0);
        Stack emptyStack = new Stack(emptyPosition, emptyPosition, emptyPosition);
        // Worklist
        HashSet<Key> todo = new HashSet<>();
        Key ent = new Key(new Position(mainInteger, 0), emptyStack);
        todo.add(ent);
        while(!todo.isEmpty()) {
            Key key = todo.iterator().next();
            Position pos = key.pos();
            Stack stack = key.stack();
            IR ir = cfg.getMethod(pos.method()).getIR();
            todo.remove(key);
            CourseCFG.CFGNode node = cfg.getNode(key);
            // Stmt stmt = cfg.getObject(id);
            SignFact in = new SignFact(ir.getVars(), (key.equals(ent)) ? 7 : 0, (key.equals(ent)) ? true : false);
            for(CourseCFG.CFGEdge e : node.in_edge) {
                Key pred = e.source;
                Position ppos = pred.pos();
                Stack pstack = pred.stack();
                switch (e.getKind()) {
                    case IF_TRUE -> {
                        SignFact nin = out.get(ppos).get(pstack).copy();
                        ConditionExp exp = ((If)cfg.get_stmt(pred)).getCondition();
                        nin.refine(true, exp.getOperator(), exp.getOperand1(), exp.getOperand2());
                        in.unionWith(nin);
                    }
                    case IF_FALSE -> {
                        SignFact nin = out.get(ppos).get(pstack).copy();
                        ConditionExp exp = ((If)cfg.get_stmt(pred)).getCondition();
                        nin.refine(false, exp.getOperator(), exp.getOperand1(), exp.getOperand2());
                        in.unionWith(nin);
                    }
                    case CALL -> {
                        Stmt stmt = cfg.get_stmt(pred);
                        var exp = ((Invoke)stmt).getInvokeExp();
                        SignFact nin = new SignFact(ir.getVars(), 0, false);
                        nin.call(out.get(ppos).get(pstack), exp.getArgs(), ir.getParams());
                        in.unionWith(nin);
                    }
                    case RETURN -> {}
                    default -> {
                        in.unionWith(out.get(ppos).get(pstack).copy());
                    }
                }
            }
            if (pos.index() < 0 && in.reachable) {
                Stmt stmt = cfg.get_stmt(key);
                Var v = ((Invoke)stmt).getResult();
                boolean hasReturn = false;
                Map<Object, Integer> returnedHeap = new HashMap<>();
                for (CourseCFG.CFGEdge edge : node.in_edge) {
                    if (edge.getKind() == CourseCFG.CFGEdge.Kind.RETURN) {
                        SignFact returned = out.get(edge.source.pos()).get(edge.source.stack());
                        if (returned.reachable) hasReturn = true;
                        if (returned.reachable) returned.heap.forEach((k, value) -> returnedHeap.merge(k, value, (a, b) -> a | b));
                    }
                }
                in.heap.putAll(returnedHeap);
                if (!hasReturn) in.reachable = false;
                if (v != null) {
                    in.clear(v);
                    for(CourseCFG.CFGEdge e : node.in_edge) {
                        if(e.getKind().equals(CourseCFG.CFGEdge.Kind.RETURN)) {
                            Key pred = e.source;
                            Position ppos = pred.pos();
                            Stack pstack = pred.stack();
                            Stmt pstmt = cfg.get_stmt(pred);
                            SignFact nin = new SignFact(ir.getVars(), 0, false);
                            nin.redire(out.get(ppos).get(pstack), ((Return)pstmt).getValue(), v);
                            in.unionWith(nin);
                        }
                    }
                }
            }
            // Keep the original CFG call policy; overridden numeric returns need a conservative summary.
            if (shared != null && pos.index() < 0) {
                Invoke call = (Invoke) cfg.get_stmt(key);
                if (call.getResult() != null && shared.targets.getOrDefault(call, Set.of()).stream()
                        .anyMatch(target -> !target.equals(call.getMethodRef().resolve())))
                    in.putabs(call.getResult(), 7);
            }
            SignFact nout = out.get(pos).get(stack);
            Boolean b = transfer(key, in, nout, cfg);
            if (b) {
                for (CourseCFG.CFGEdge e : node.out_edge) {
                    todo.add(e.target);
                }
            }
        }
        
        if (shared != null) cfg.nodes.forEach((key, node) -> {
            shared.recent = key.stack().first().method() == 0 ? null : (Invoke) cfg.getMethod(key.stack().first().method()).getIR().getStmt(key.stack().first().index() - 1);
            shared.older = key.stack().second().method() == 0 ? null : (Invoke) cfg.getMethod(key.stack().second().method()).getIR().getStmt(key.stack().second().index() - 1);
            if (key.pos().index() > 0 && key.pos().index() <= cfg.getMethod(key.pos().method()).getIR().getStmts().size()) {
                // For an application call the result is assigned at the resume node.
                Position resume = new Position(key.pos().method(), -key.pos().index());
                var facts = out.getOrDefault(resume, out.get(key.pos()));
                shared.collect(cfg.get_stmt(key), facts.get(key.stack()));
            }
        });
        var result = new CourseResult();
        var all = new TreeSet<Integer>();
        var queries = new TreeMap<Integer, Boolean>();
        World.get().getClassHierarchy().applicationClasses().forEach(c -> {
            if (c.getName().equals("benchmark.internal.Benchmark")) return;
            for (var method : c.getDeclaredMethods()) {
                if (method.isAbstract() || method.isNative()) continue;
                for (var statement : method.getIR()) {
                    if (!(statement instanceof Invoke call) || !Markers.isMarker(call)) continue;
                    var exp = call.getInvokeExp();
                    var ref = exp.getMethodRef();
                    int i = Markers.id(call);
                    switch (ref.getName()) {
                        case "alloc" -> all.add(i);
                        case "testSign" -> {
                            queries.put(i, true);
                            Var qv = exp.getArg(1);
                            IR ir = method.getIR();
                            SignFact gather = new SignFact(ir.getVars(), 0, false);
                            Position pos = new Position(cfg.getIndex(method), statement.getIndex() + 1);
                            out.getOrDefault(pos, new HashMap<>()).forEach((stack, fact) -> {
                                gather.unionWith(fact);
                            });
                            result.sign(i, gather.result2str(qv));
                        }
                        case "test" -> queries.put(i, false);
                    }
                }
            }
        });
        queries.forEach((i, sign) -> {
            if (!sign) result.pointsTo(i, all);
        });
        return result;
    }
}
