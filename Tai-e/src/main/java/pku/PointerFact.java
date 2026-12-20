package pku;

import java.util.Set;
import java.util.TreeSet;

public class PointerFact {
    public Set<Integer> vset = new TreeSet<>();
    public boolean add(Integer x) {
        return vset.add(x);

    }
    public boolean union(PointerFact fact) {
        return vset.addAll(fact.vset);
    }
    public PointerFact copy() {
        PointerFact fact = new PointerFact();
        fact.vset.addAll(vset);
        return fact;
    }
}
