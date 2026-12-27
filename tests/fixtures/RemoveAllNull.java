import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentSkipListSet;
import java.util.function.Supplier;

/** Which side removeAll walks, seen through the nulls that the other side refuses. */
public class RemoveAllNull {
    static final class Keys extends AbstractSet<Object> {
        final Map<Object, Object> map;

        Keys(Map<Object, Object> map) {
            this.map = map;
        }

        @Override
        public boolean add(Object key) {
            return map.put(key, "v") == null;
        }

        @Override
        public int size() {
            return map.size();
        }

        @Override
        public Iterator<Object> iterator() {
            return map.keySet().iterator();
        }

        @Override
        public boolean removeAll(Collection<?> c) {
            return map.keySet().removeAll(c);
        }

        @Override
        public boolean retainAll(Collection<?> c) {
            return map.keySet().retainAll(c);
        }
    }

    static void run(String name, Supplier<Object> call) {
        String result;
        try {
            result = String.valueOf(call.get());
        } catch (RuntimeException e) {
            result = e.getClass().getSimpleName();
        }
        System.out.println(name + ": " + result);
    }

    // Sets that compare differently from equals show which side is walked: walking the set asks the
    // argument's contains, and walking the argument asks the set's.
    static void setArguments() {
        for (int[] sizes : new int[][] {{1, 1}, {2, 2}, {5, 5}, {2, 1}, {1, 20}}) {
            for (String name : new String[] {"HashSet", "TreeSet", "newKeySet", "Properties keys",
                "Properties entries", "map entries"}) {
                Properties p = new Properties();
                Map<Object, Object> map = new ConcurrentHashMap<>();
                Set<Object> set = switch (name) {
                    case "HashSet" -> new HashSet<>();
                    case "TreeSet" -> new TreeSet<>();
                    case "newKeySet" -> ConcurrentHashMap.newKeySet();
                    case "Properties keys" -> p.keySet();
                    default -> null;
                };
                boolean entries = set == null;
                for (int i = 0; i < sizes[0]; i++) {
                    String key = i == 0 ? "a" : "y" + i;
                    p.put(key, "v");
                    map.put(key, "v");
                    if (name.equals("HashSet") || name.equals("TreeSet") || name.equals("newKeySet")) {
                        set.add(key);
                    }
                }
                Set<Object> other = new TreeSet<>((x, y) -> String.valueOf(x).compareToIgnoreCase(String.valueOf(y)));
                if (entries) {
                    other.add(Map.entry("A", "v"));
                } else {
                    other.add("A");
                }
                while (other.size() < sizes[1]) {
                    other.add(entries ? Map.entry("z" + other.size(), "v") : "z" + other.size());
                }
                Set<Object> walked = !entries ? set
                        : (Set) (name.equals("map entries") ? map.entrySet() : p.entrySet());
                run(name + " " + sizes[0] + "," + sizes[1] + " set argument",
                        () -> walked.removeAll(other) + " " + walked.size());
            }
        }
        run("newKeySet, a larger set with null", () -> {
            Set<Object> set = ConcurrentHashMap.newKeySet();
            set.add(1);
            Set<Object> other = new HashSet<>(Collections.singleton(null));
            for (int i = 1; i <= 20; i++) {
                other.add(i);
            }
            return set.removeAll(other) + " " + set.size();
        });
    }

    public static void main(String[] args) {
        Map<String, Supplier<Set<Object>>> sets = new LinkedHashMap<>();
        sets.put("HashSet", HashSet::new);
        sets.put("LinkedHashSet", LinkedHashSet::new);
        sets.put("TreeSet", TreeSet::new);
        sets.put("TreeSet of nulls", () -> new TreeSet<>(Comparator.nullsFirst((a, b) -> (Integer) a - (Integer) b)));
        sets.put("ConcurrentSkipListSet", ConcurrentSkipListSet::new);
        sets.put("newKeySet", ConcurrentHashMap::newKeySet);
        sets.put("newSetFromMap", () -> Collections.newSetFromMap(new HashMap<>()));
        sets.put("synchronizedSet", () -> Collections.synchronizedSet(new HashSet<>()));
        sets.put("checkedSet", () -> Collections.checkedSet(new HashSet<>(), Object.class));
        sets.put("HashMap keys", () -> new Keys(new HashMap<>()));
        sets.put("LinkedHashMap keys", () -> new Keys(new LinkedHashMap<>()));
        sets.put("TreeMap keys", () -> new Keys(new TreeMap<>()));
        sets.put("IdentityHashMap keys", () -> new Keys(new IdentityHashMap<>()));
        sets.put("Hashtable keys", () -> new Keys(new Hashtable<>()));
        for (var maker : sets.entrySet()) {
            // Sizes of the set and of the argument.
            for (int[] sizes : new int[][] {{1, 0}, {1, 1}, {1, 2}, {2, 1}, {2, 2}}) {
                for (boolean nullInSet : new boolean[] {true, false}) {
                    run(maker.getKey() + " " + sizes[0] + "," + sizes[1] + (nullInSet ? " null in set" : " null given"),
                            () -> {
                                Set<Object> set = maker.getValue().get();
                                for (int i = 0; i < sizes[0]; i++) {
                                    set.add(nullInSet && i == 0 ? null : (Object) (i + 1));
                                }
                                Object[] given = new Object[sizes[1]];
                                for (int i = 0; i < given.length; i++) {
                                    given[i] = 50 + i;
                                }
                                if (!nullInSet && given.length > 0) {
                                    given[0] = null;
                                }
                                Collection<Object> other = nullInSet ? List.of(given)
                                        : new ArrayList<>(Arrays.asList(given));
                                return set.removeAll(other) + " " + set.size();
                            });
                }
            }
            run(maker.getKey() + " removes itself", () -> {
                Set<Object> set = maker.getValue().get();
                set.add(1);
                set.add(2);
                return set.removeAll(set) + " " + set;
            });
        }
        run("HashSet null argument", () -> new HashSet<>().removeAll(null));
        run("newKeySet null argument", () -> ConcurrentHashMap.newKeySet().removeAll(null));
        setArguments();
        Map<Integer, Integer> identity = new IdentityHashMap<>();
        identity.put(1, 2);
        run("IdentityHashMap entries, none given", () -> identity.entrySet().removeAll(new ArrayList<>() {
            @Override
            public boolean contains(Object o) {
                System.out.println("asked " + o);
                return false;
            }
        }));
    }
}
