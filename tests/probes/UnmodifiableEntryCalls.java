import java.util.AbstractMap;
import java.util.AbstractSet;
import java.util.Collection;
import java.util.Collections;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/** Which calls the entry set of an unmodifiable map makes on its argument and on the wrapped map's set. */
public class UnmodifiableEntryCalls {
    static final Map<String, Integer> CONTENTS = new TreeMap<>(Map.of("a", 1, "b", 2));

    /** A set of the contents that names each call. */
    static final class Logged extends AbstractSet<Map.Entry<String, Integer>> {
        final String name;

        Logged(String name) {
            this.name = name;
        }

        @Override
        public Iterator<Map.Entry<String, Integer>> iterator() {
            System.out.println("  " + name + ".iterator");
            return CONTENTS.entrySet().iterator();
        }

        @Override
        public int size() {
            System.out.println("  " + name + ".size");
            return CONTENTS.size();
        }

        @Override
        public boolean contains(Object o) {
            System.out.println("  " + name + ".contains, reads nothing before");
            return CONTENTS.entrySet().contains(o);
        }

        @Override
        public boolean containsAll(Collection<?> c) {
            System.out.println("  " + name + ".containsAll");
            return super.containsAll(c);
        }

        @Override
        public boolean equals(Object o) {
            System.out.println("  " + name + ".equals");
            return super.equals(o);
        }

        @Override
        public int hashCode() {
            return super.hashCode();
        }
    }

    static final class Asked implements Map.Entry<String, Integer> {
        @Override
        public String getKey() {
            System.out.println("  argument.getKey");
            return "a";
        }

        @Override
        public Integer getValue() {
            System.out.println("  argument.getValue");
            return 1;
        }

        @Override
        public Integer setValue(Integer value) {
            throw new UnsupportedOperationException();
        }
    }

    public static void main(String[] args) {
        Set<Map.Entry<String, Integer>> entries = Collections.unmodifiableMap(new AbstractMap<String, Integer>() {
            @Override
            public Set<Map.Entry<String, Integer>> entrySet() {
                return new Logged("wrapped");
            }
        }).entrySet();
        System.out.println("contains an entry");
        System.out.println(entries.contains(new Asked()));
        System.out.println("contains a string");
        System.out.println(entries.contains("a"));
        System.out.println("containsAll");
        System.out.println(entries.containsAll(List.of(Map.entry("x", 1), Map.entry("a", 1))));
        System.out.println("equals a set");
        System.out.println(entries.equals(new Logged("other")));
        System.out.println("equals a smaller set");
        System.out.println(entries.equals(Set.of(Map.entry("a", 1))));
        System.out.println("equals itself");
        System.out.println(entries.equals(entries));
    }
}
