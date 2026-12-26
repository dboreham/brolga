import java.util.AbstractCollection;
import java.util.AbstractMap;
import java.util.AbstractSet;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.NavigableSet;
import java.util.Set;
import java.util.Spliterator;
import java.util.concurrent.ConcurrentNavigableMap;
import java.util.concurrent.ConcurrentSkipListMap;
import java.util.concurrent.ConcurrentSkipListSet;
import java.util.function.Supplier;

/**
 * ConcurrentSkipListMap and ConcurrentSkipListSet when the code they call changes them or throws:
 * a key's compareTo, a comparator, a value's equals, a key's toString, the functions given to
 * compute, merge, forEach, replaceAll and removeIf, and the collection or map given to a bulk
 * method. Each case prints what the call returned or threw and the map afterwards with its size,
 * and checks that the map is whole: in order, of that size, and with every key it shows found.
 *
 * <p>The classes are weakly consistent, so a call may or may not see what was added or removed
 * beside it while it ran, and which keys a search compares is not fixed. No case here depends on
 * either: a change made in a comparison leaves alone what the call is about, and an iteration
 * prints only the keys that were there throughout.
 */
public class SkipListCallbacks {
    /** What the next comparison does, once. */
    static Runnable onCompare;
    /** What the next equality test of values does, once. */
    static Runnable onEquals;
    static int calls;
    static final int LIMIT = 20_000;

    /** Counts a callback, which fails once there were more than any case here needs. */
    static void count() {
        if (++calls > LIMIT) {
            throw new AssertionError("more than " + LIMIT + " callbacks");
        }
    }

    record K(int id) implements Comparable<K> {
        @Override
        public int compareTo(K other) {
            count();
            Runnable once = onCompare;
            onCompare = null;
            if (once != null) {
                once.run();
            }
            return Integer.compare(id, other.id);
        }

        @Override
        public String toString() {
            return "K" + id;
        }
    }

    static final class V {
        final String name;

        V(String name) {
            this.name = name;
        }

        @Override
        public boolean equals(Object o) {
            count();
            Runnable once = onEquals;
            onEquals = null;
            if (once != null) {
                once.run();
            }
            return o instanceof V v && v.name.equals(name);
        }

        @Override
        public int hashCode() {
            return name.hashCode();
        }

        @Override
        public String toString() {
            return name;
        }
    }

    static final class Refusal extends RuntimeException {
        private static final long serialVersionUID = 1;
    }

    static K k(int id) {
        return new K(id);
    }

    static V v(String name) {
        return new V(name);
    }

    static ConcurrentSkipListMap<K, V> m;

    static void fill() {
        onCompare = null;
        onEquals = null;
        m = new ConcurrentSkipListMap<>();
        for (int id = 10; id <= 90; id += 10) {
            m.put(k(id), v("v" + id));
        }
    }

    /** Runs the change a given number of times, each at the next comparison after the one before. */
    static Runnable times(int n, Runnable change) {
        return new Runnable() {
            int left = n;

            @Override
            public void run() {
                if (--left > 0) {
                    onCompare = this;
                }
                change.run();
            }
        };
    }

    /** Whether the map is in order, of the size it reports, and finds every key it shows. */
    static boolean whole(ConcurrentSkipListMap<K, V> map) {
        onCompare = null;
        onEquals = null;
        List<K> keys = new ArrayList<>();
        for (Iterator<K> it = map.keySet().iterator(); it.hasNext();) {
            count();
            keys.add(it.next());
        }
        List<K> down = new ArrayList<>();
        for (Iterator<K> it = map.descendingKeySet().iterator(); it.hasNext();) {
            count();
            down.add(it.next());
        }
        boolean whole = keys.size() == map.size() && down.size() == keys.size() && map.isEmpty() == keys.isEmpty();
        for (int i = 0; i < keys.size(); i++) {
            whole &= i == 0 || keys.get(i - 1).id() < keys.get(i).id();
            whole &= down.get(keys.size() - 1 - i) == keys.get(i);
            whole &= map.containsKey(keys.get(i)) && map.get(keys.get(i)) != null;
            whole &= i == 0 ? map.lowerKey(keys.get(i)) == null : map.lowerKey(keys.get(i)) == keys.get(i - 1);
            whole &= map.ceilingKey(keys.get(i)) == keys.get(i);
        }
        whole &= keys.isEmpty() ? map.firstEntry() == null : map.firstKey() == keys.get(0)
                && map.lastKey() == keys.get(keys.size() - 1);
        return whole;
    }

    static String outcome(Supplier<Object> call) {
        calls = 0;
        try {
            return String.valueOf(call.get());
        } catch (RuntimeException e) {
            return e.getClass().getName();
        } finally {
            onCompare = null;
            onEquals = null;
            calls = 0;
        }
    }

    static void show(String label, Supplier<Object> call) {
        String outcome = outcome(call);
        calls = 0;
        System.out.println("  " + label + ": " + outcome + " " + m + " " + m.size() + (whole(m) ? "" : " NOT WHOLE"));
        calls = 0;
    }

    /**
     * As show, for a case whose changes are made at comparisons that not every search makes: the
     * map afterwards depends on them and is checked, not printed.
     */
    static void showWhole(String label, Supplier<Object> call) {
        String outcome = outcome(call);
        calls = 0;
        System.out.println("  " + label + ": " + outcome + (whole(m) ? "" : " NOT WHOLE"));
        calls = 0;
    }

    static void drop(int... ids) {
        for (int id : ids) {
            m.remove(k(id));
        }
    }

    static void give(int... ids) {
        for (int id : ids) {
            m.put(k(id), v("n" + id));
        }
    }

    /** The ids among the given ones, in the order the list has them. */
    static List<Integer> among(List<?> seen, Integer... ids) {
        List<Integer> found = new ArrayList<>();
        for (Object e : seen) {
            Object key = e instanceof Map.Entry<?, ?> entry ? entry.getKey() : e;
            found.add(key instanceof K key1 ? key1.id() : Integer.parseInt(((V) key).name.substring(1)));
        }
        found.retainAll(List.of(ids));
        return found;
    }

    static void comparisons() {
        System.out.println("a comparison changes the map");
        fill();
        onCompare = () -> {
            drop(20, 60);
            give(25, 65);
        };
        show("get, other keys removed and added", () -> m.get(k(50)));
        fill();
        onCompare = times(5, new Runnable() {
            int next = 100;

            @Override
            public void run() {
                drop(next - 1);
                give(next++);
                drop(next % 2 == 0 ? 20 : 80);
            }
        });
        show("get, five comparisons each change it", () -> m.get(k(50)));
        fill();
        onCompare = () -> m.clear();
        show("get of an absent key, everything removed", () -> m.get(k(55)));
        fill();
        onCompare = () -> drop(50);
        show("get of an absent key, a key removed", () -> m.get(k(45)) + " " + m.containsKey(k(45)));
        fill();
        onCompare = () -> drop(40, 50, 60);
        show("put, its neighbours removed", () -> m.put(k(55), v("new")));
        fill();
        onCompare = () -> m.clear();
        show("put, everything removed", () -> m.put(k(55), v("new")));
        fill();
        onCompare = () -> give(51, 52, 53, 54, 56, 57, 58, 59);
        show("put, neighbours added", () -> m.put(k(55), v("new")));
        fill();
        onCompare = () -> drop(10, 20, 30, 40, 60, 70, 80, 90);
        show("put of a key it has, the others removed", () -> m.put(k(50), v("new")));
        fill();
        onCompare = times(6, new Runnable() {
            int next = 100;

            @Override
            public void run() {
                give(next++, 50 - next % 7);
                drop(next % 2 == 0 ? 20 : 80, 40);
            }
        });
        show("put, six comparisons each change it", () -> m.put(k(55), v("new")));
        fill();
        onCompare = () -> drop(60, 70);
        show("putIfAbsent, others removed", () -> m.putIfAbsent(k(50), v("new")) + " " + m.putIfAbsent(k(65), v("new")));
        fill();
        onCompare = () -> drop(40, 60);
        show("remove, its neighbours removed", () -> m.remove(k(50)));
        fill();
        onCompare = () -> give(45, 49, 51, 55);
        show("remove, neighbours added", () -> m.remove(k(50)));
        fill();
        onCompare = () -> m.clear();
        show("remove of an absent key, everything removed", () -> m.remove(k(55)));
        fill();
        onCompare = () -> {
            drop(10, 20, 30, 40);
            give(1, 2, 3);
        };
        show("remove of the last key, the first ones replaced", () -> m.remove(k(90)));
        fill();
        onCompare = () -> drop(60, 70);
        show("higherKey, the next two removed", () -> m.higherKey(k(50)) + " " + m.ceilingKey(k(51)));
        fill();
        onCompare = () -> drop(40, 30);
        show("lowerKey, the two before removed", () -> m.lowerKey(k(50)) + " " + m.floorKey(k(49)));
        fill();
        onCompare = () -> drop(10, 20, 30, 40, 50, 60, 70, 80, 90);
        show("ceilingEntry, everything removed", () -> m.ceilingEntry(k(45)) + " " + m.floorEntry(k(45)));
        fill();
        onCompare = () -> {
            drop(40, 60);
            give(45, 55);
        };
        show("floorKey and ceilingKey of a key it has, the neighbours replaced",
                () -> m.floorKey(k(50)) + " " + m.ceilingKey(k(50)) + " " + m.containsKey(k(50)));
        fill();
        onCompare = () -> drop(20, 30);
        show("replace, others removed", () -> m.replace(k(50), v("new")) + " " + m.replace(k(55), v("new")));
        fill();
        onCompare = () -> drop(20, 30);
        show("computeIfAbsent, others removed", () -> m.computeIfAbsent(k(55), key -> v("new")));
        fill();
        onCompare = () -> drop(20, 30);
        show("compute, others removed", () -> m.compute(k(50), (key, old) -> v(old + "!")));
        fill();
        onCompare = () -> drop(20, 30);
        show("merge, others removed", () -> m.merge(k(50), v("+"), (a, b) -> v(a.name + b.name)));
        fill();
        onCompare = () -> drop(10, 20);
        show("the first comparison of a new map's put", () -> {
            ConcurrentSkipListMap<K, V> fresh = new ConcurrentSkipListMap<>();
            onCompare = () -> fresh.put(k(1), v("inside"));
            return fresh.put(k(2), v("outside")) + " " + fresh + " " + fresh.size() + " " + whole(fresh);
        });

        System.out.println("a comparison with a bound changes the map");
        fill();
        show("a range's first key, removed while it is checked", () -> {
            ConcurrentNavigableMap<K, V> range = m.subMap(k(20), k(80));
            onCompare = () -> drop(30, 40);
            return range.firstKey().id() >= 20;
        });
        fill();
        show("a range's last entry, the last keys removed", () -> {
            ConcurrentNavigableMap<K, V> range = m.subMap(k(20), k(80));
            onCompare = () -> drop(60, 50);
            return range.lastKey().id() <= 70;
        });
        fill();
        show("a range's poll, the others in it removed", () -> {
            ConcurrentNavigableMap<K, V> range = m.subMap(k(20), true, k(40), true);
            onCompare = () -> drop(30, 40);
            Map.Entry<K, V> polled = range.pollLastEntry();
            return polled == null || (polled.getValue() != null && polled.getKey().id() >= 20);
        });
        fill();
        show("a range's get, others removed", () -> {
            ConcurrentNavigableMap<K, V> range = m.subMap(k(20), k(80));
            onCompare = () -> drop(20, 70, 90);
            return range.get(k(50)) + " " + range.get(k(80)) + " " + range.containsKey(k(30));
        });
        fill();
        show("a range's put and remove, others removed", () -> {
            ConcurrentNavigableMap<K, V> range = m.subMap(k(20), k(80));
            onCompare = () -> drop(20, 70, 90);
            String put = range.put(k(55), v("new")) + " ";
            onCompare = () -> drop(30, 60);
            return put + range.remove(k(50));
        });
        fill();
        showWhole("a range's size and emptiness, keys outside it removed", () -> {
            ConcurrentNavigableMap<K, V> range = m.subMap(k(20), k(80));
            onCompare = times(3, new Runnable() {
                int id = 80;

                @Override
                public void run() {
                    drop(id);
                    id += 10;
                    drop(10);
                }
            });
            return range.size() + " " + range.isEmpty();
        });
        fill();
        showWhole("a range's clear, keys added outside it", () -> {
            ConcurrentNavigableMap<K, V> range = m.subMap(k(20), k(80));
            onCompare = times(4, new Runnable() {
                int id = 100;

                @Override
                public void run() {
                    give(id++);
                    give(100 - id);
                }
            });
            range.clear();
            return range.size();
        });
        fill();
        showWhole("a range's iteration, keys removed as each is checked", () -> {
            ConcurrentNavigableMap<K, V> range = m.subMap(k(20), k(80));
            List<K> seen = new ArrayList<>();
            int[] id = {30};
            for (K key : range.keySet()) {
                count();
                seen.add(key);
                onCompare = () -> {
                    drop(id[0]);
                    id[0] += 20;
                };
            }
            return "kept ones once each " + among(seen, 20, 40, 60);
        });
        fill();
        showWhole("a descending range's iteration, keys removed as each is checked", () -> {
            ConcurrentNavigableMap<K, V> range = m.subMap(k(20), true, k(80), true).descendingMap();
            List<V> seen = new ArrayList<>();
            int[] id = {70};
            for (V value : range.values()) {
                count();
                seen.add(value);
                onCompare = () -> {
                    drop(id[0]);
                    id[0] -= 20;
                };
            }
            return "kept ones once each " + among(seen, 80, 60, 40, 20);
        });
        fill();
        show("a range of a range, a bound's comparison changes the map", () -> {
            ConcurrentNavigableMap<K, V> range = m.subMap(k(20), k(80));
            onCompare = () -> drop(30, 40);
            return range.subMap(k(30), k(70)) + " " + range.headMap(k(50)).size() + " " + range.tailMap(k(50), false);
        });
        fill();
        showWhole("an iterator that goes on from a removed key", () -> {
            Iterator<K> it = m.keySet().iterator();
            List<K> seen = new ArrayList<>();
            seen.add(it.next());
            seen.add(it.next());
            drop(30, 40);
            onCompare = () -> drop(50, 60);
            while (it.hasNext()) {
                count();
                seen.add(it.next());
            }
            return "kept ones once each " + among(seen, 10, 20, 70, 80, 90);
        });

        System.out.println("a comparison throws");
        fill();
        onCompare = () -> {
            throw new Refusal();
        };
        show("get", () -> m.get(k(50)));
        onCompare = () -> {
            throw new Refusal();
        };
        show("put", () -> m.put(k(55), v("new")));
        onCompare = () -> {
            throw new Refusal();
        };
        show("remove", () -> m.remove(k(50)));
        onCompare = () -> {
            drop(20);
            throw new Refusal();
        };
        show("remove, after it removed another key", () -> m.remove(k(50)));
        onCompare = () -> {
            throw new Refusal();
        };
        show("computeIfAbsent", () -> m.computeIfAbsent(k(55), key -> v("new")));
        show("a range", () -> {
            onCompare = () -> {
                throw new Refusal();
            };
            return m.subMap(k(30), k(70));
        });
        show("a range's iterator", () -> {
            ConcurrentNavigableMap<K, V> range = m.subMap(k(30), k(70));
            Iterator<K> it = range.keySet().iterator();
            onCompare = () -> {
                throw new Refusal();
            };
            String first;
            try {
                first = String.valueOf(it.next());
            } catch (Refusal e) {
                first = "refused";
            }
            List<K> rest = new ArrayList<>();
            it.forEachRemaining(rest::add);
            return first + " " + among(rest, 40, 50, 60);
        });
        show("a new map's first put", () -> {
            ConcurrentSkipListMap<K, V> fresh = new ConcurrentSkipListMap<>();
            onCompare = () -> {
                throw new Refusal();
            };
            try {
                return fresh.put(k(1), v("one"));
            } finally {
                System.out.println("    " + fresh + " " + fresh.size() + " " + fresh.put(k(1), v("one")) + " " + fresh);
            }
        });
    }

    static void comparators() {
        System.out.println("a comparator changes the map");
        Runnable[] once = new Runnable[1];
        Comparator<Integer> order = (a, b) -> {
            count();
            Runnable change = once[0];
            once[0] = null;
            if (change != null) {
                change.run();
            }
            return Integer.compare(b, a);
        };
        ConcurrentSkipListMap<Integer, String> map = new ConcurrentSkipListMap<>(order);
        Runnable refill = () -> {
            once[0] = null;
            map.clear();
            for (int key = 10; key <= 90; key += 10) {
                map.put(key, "v" + key);
            }
        };
        Supplier<String> state = () -> {
            once[0] = null;
            int size = 0;
            Integer before = null;
            boolean whole = true;
            for (Integer key : map.keySet()) {
                count();
                whole &= before == null || before > key;
                whole &= map.containsKey(key);
                before = key;
                size++;
            }
            calls = 0;
            return map + " " + map.size() + (whole && size == map.size() ? "" : " NOT WHOLE");
        };
        refill.run();
        once[0] = () -> {
            map.remove(20);
            map.put(25, "n25");
        };
        System.out.println("  get: " + outcome(() -> map.get(50)) + " " + state.get());
        refill.run();
        once[0] = () -> {
            map.remove(60);
            map.remove(40);
        };
        System.out.println("  put: " + outcome(() -> map.put(55, "new")) + " " + state.get());
        refill.run();
        once[0] = map::clear;
        System.out.println("  remove, everything removed: " + outcome(() -> map.remove(55)) + " " + state.get());
        refill.run();
        once[0] = () -> {
            map.remove(60);
            map.remove(70);
        };
        System.out.println("  lowerKey, in its order: " + outcome(() -> map.lowerKey(50)) + " " + state.get());
        refill.run();
        System.out.println("  a range: " + outcome(() -> {
            ConcurrentNavigableMap<Integer, String> range = map.subMap(80, 20);
            once[0] = () -> {
                map.remove(10);
                map.remove(90);
            };
            String first = range.firstKey() + " " + range.lastKey() + " " + range.size() + " ";
            once[0] = () -> map.put(95, "n95");
            return first + range.pollFirstEntry() + " " + range;
        }) + " " + state.get());
        refill.run();
        ConcurrentSkipListSet<Integer> set = new ConcurrentSkipListSet<>(order);
        set.addAll(map.keySet());
        once[0] = () -> {
            set.remove(20);
            set.add(25);
        };
        System.out.println("  a set's add, remove and contains: " + outcome(() -> {
            String added = set.add(55) + " ";
            once[0] = () -> set.remove(90);
            String removed = set.remove(50) + " ";
            once[0] = () -> set.add(5);
            return added + removed + set.contains(40) + " " + set + " " + set.size();
        }));
        once[0] = () -> {
            throw new Refusal();
        };
        System.out.println("  a comparator that throws: " + outcome(() -> map.put(55, "new")) + " " + state.get());
    }

    static void equalities() {
        System.out.println("an equality test changes the map");
        fill();
        onEquals = () -> drop(40, 60);
        show("remove(key, value), others removed", () -> m.remove(k(50), v("v50")));
        fill();
        onEquals = () -> drop(50);
        show("remove(key, value), the mapping removed", () -> m.remove(k(50), v("v50")));
        fill();
        onEquals = () -> m.put(k(50), v("v50"));
        show("remove(key, value), the value replaced by an equal one", () -> m.remove(k(50), v("v50")));
        fill();
        onEquals = () -> m.put(k(50), v("other"));
        show("remove(key, value), the value replaced by another", () -> m.remove(k(50), v("v50")));
        fill();
        onEquals = () -> {
            drop(50);
            m.put(k(50), v("v50"));
        };
        show("remove(key, value), the mapping removed and put back", () -> m.remove(k(50), v("v50")));
        fill();
        onEquals = () -> m.clear();
        show("remove(key, value), everything removed", () -> m.remove(k(50), v("v50")));
        fill();
        onEquals = () -> drop(40, 60);
        show("replace(key, old, new), others removed", () -> m.replace(k(50), v("v50"), v("new")));
        fill();
        onEquals = () -> drop(50);
        show("replace(key, old, new), the mapping removed", () -> m.replace(k(50), v("v50"), v("new")));
        fill();
        onEquals = () -> m.put(k(50), v("v50"));
        show("replace(key, old, new), the value replaced by an equal one", () -> m.replace(k(50), v("v50"), v("new")));
        fill();
        onEquals = () -> m.put(k(50), v("other"));
        show("replace(key, old, new), the value replaced by another", () -> m.replace(k(50), v("v50"), v("new")));
        fill();
        onEquals = () -> {
            drop(20, 30);
            give(95);
        };
        show("containsValue, others removed and added", () -> m.containsValue(v("v90")) + " " + m.containsValue(v("none")));
        fill();
        onEquals = () -> m.clear();
        show("containsValue, everything removed", () -> m.containsValue(v("none")));
        fill();
        onEquals = () -> drop(20, 30);
        show("values().contains, others removed", () -> m.values().contains(v("v90")));
        fill();
        onEquals = () -> drop(20, 30, 60);
        show("values().remove, others removed", () -> m.values().remove(v("v50")));
        fill();
        onEquals = () -> drop(20, 30);
        show("a range's values().remove, others removed", () -> m.subMap(k(20), k(80)).values().remove(v("v70")));
        fill();
        onEquals = () -> drop(40, 60);
        show("entrySet().contains, others removed", () -> m.entrySet().contains(Map.entry(k(50), v("v50"))));
        fill();
        onEquals = () -> drop(40, 60);
        show("entrySet().remove, others removed", () -> m.entrySet().remove(Map.entry(k(50), v("v50"))));
        fill();
        onEquals = () -> drop(50);
        show("entrySet().remove, the mapping removed", () -> m.entrySet().remove(Map.entry(k(50), v("v50"))));
        fill();
        onEquals = () -> drop(80, 90);
        show("values().removeAll, others removed", () -> m.values().removeAll(List.of(v("v20"), v("v80"))));
        fill();
        onEquals = () -> drop(80, 90);
        show("values().retainAll, others removed", () -> m.values().retainAll(List.of(v("v20"), v("v80"), v("v70"))));
        fill();
        show("equals, the other map removes from this one", () -> {
            Map<K, V> other = new AbstractMap<>() {
                final Map<K, V> copy = new HashMap<>(m);

                @Override
                public Set<Map.Entry<K, V>> entrySet() {
                    return copy.entrySet();
                }

                @Override
                public V get(Object key) {
                    drop(20);
                    return copy.get(key);
                }
            };
            m.equals(other);
            m.subMap(k(30), k(90)).equals(other);
            return "returned";
        });
        fill();
        onEquals = () -> drop(30, 50);
        show("equals, a value's test removes others", () -> {
            m.equals(new HashMap<>(m));
            return "returned";
        });
        fill();
        onEquals = () -> {
            throw new Refusal();
        };
        show("remove(key, value), the test throws", () -> m.remove(k(50), v("v50")));
        onEquals = () -> {
            throw new Refusal();
        };
        show("replace(key, old, new), the test throws", () -> m.replace(k(50), v("v50"), v("new")));
        onEquals = () -> {
            throw new Refusal();
        };
        show("values().remove, the test throws", () -> m.values().remove(v("v50")));
    }

    static void functions() {
        System.out.println("a function changes the map");
        int[] applied = {0};
        fill();
        show("compute, the function removes other keys", () -> m.compute(k(50), (key, old) -> {
            count();
            drop(40, 60);
            return v(old + "!");
        }));
        fill();
        applied[0] = 0;
        show("compute, the function first replaces the value", () -> m.compute(k(50), (key, old) -> {
            count();
            if (applied[0]++ == 0) {
                m.put(key, v("inside"));
            }
            return v(old + "!");
        }) + " after " + applied[0]);
        fill();
        applied[0] = 0;
        show("compute, the function first removes the mapping", () -> m.compute(k(50), (key, old) -> {
            count();
            if (applied[0]++ == 0) {
                m.remove(key);
            }
            return v(old + "!");
        }) + " after " + applied[0]);
        fill();
        applied[0] = 0;
        show("compute of an absent key, the function first maps it", () -> m.compute(k(55), (key, old) -> {
            count();
            if (applied[0]++ == 0) {
                m.put(key, v("inside"));
            }
            return v(old + "!");
        }) + " after " + applied[0]);
        fill();
        applied[0] = 0;
        show("compute to nothing, the function first replaces the value", () -> m.compute(k(50), (key, old) -> {
            count();
            if (applied[0]++ == 0) {
                m.put(key, v("inside"));
            }
            return null;
        }) + " after " + applied[0]);
        fill();
        show("compute, the function clears the map", () -> m.compute(k(50), (key, old) -> {
            count();
            m.clear();
            return v(old + "!");
        }));
        fill();
        show("compute, the function throws", () -> m.compute(k(50), (key, old) -> {
            drop(20);
            throw new Refusal();
        }));
        fill();
        applied[0] = 0;
        show("computeIfAbsent, the function maps the key", () -> m.computeIfAbsent(k(55), key -> {
            count();
            applied[0]++;
            m.put(key, v("inside"));
            return v("outside");
        }) + " after " + applied[0]);
        fill();
        show("computeIfAbsent, the function removes other keys", () -> m.computeIfAbsent(k(55), key -> {
            count();
            drop(50, 60);
            return v("new");
        }));
        fill();
        show("computeIfAbsent to nothing, the function removes other keys", () -> m.computeIfAbsent(k(55), key -> {
            count();
            drop(50, 60);
            return null;
        }));
        fill();
        applied[0] = 0;
        show("computeIfPresent, the function first removes the mapping", () -> m.computeIfPresent(k(50), (key, old) -> {
            count();
            applied[0]++;
            m.remove(key);
            return v(old + "!");
        }) + " after " + applied[0]);
        fill();
        applied[0] = 0;
        show("computeIfPresent, the function first replaces the value", () -> m.computeIfPresent(k(50), (key, old) -> {
            count();
            if (applied[0]++ == 0) {
                m.put(key, v("inside"));
            }
            return v(old + "!");
        }) + " after " + applied[0]);
        fill();
        applied[0] = 0;
        show("merge, the function first replaces the value", () -> m.merge(k(50), v("+"), (old, given) -> {
            count();
            if (applied[0]++ == 0) {
                m.put(k(50), v("inside"));
            }
            return v(old.name + given.name);
        }) + " after " + applied[0]);
        fill();
        applied[0] = 0;
        show("merge, the function first removes the mapping", () -> m.merge(k(50), v("+"), (old, given) -> {
            count();
            if (applied[0]++ == 0) {
                drop(50);
            }
            return v(old.name + given.name);
        }) + " after " + applied[0]);
        fill();
        show("merge to nothing, the function removes other keys", () -> m.merge(k(50), v("+"), (old, given) -> {
            count();
            drop(40, 60);
            return null;
        }));
        fill();
        show("forEach, the action removes keys ahead and behind", () -> {
            List<K> seen = new ArrayList<>();
            m.forEach((key, value) -> {
                count();
                seen.add(key);
                if (key.id() == 30) {
                    drop(10, 30, 40, 50);
                    give(5, 45);
                }
            });
            return "kept ones once each " + among(seen, 10, 20, 30, 60, 70, 80, 90);
        });
        fill();
        show("forEach, the action clears the map", () -> {
            List<K> seen = new ArrayList<>();
            m.forEach((key, value) -> {
                count();
                seen.add(key);
                m.clear();
            });
            return seen;
        });
        fill();
        show("forEach, the action throws", () -> {
            m.forEach((key, value) -> {
                drop(90);
                throw new Refusal();
            });
            return "returned";
        });
        fill();
        show("a range's forEach, the action removes keys", () -> {
            List<K> seen = new ArrayList<>();
            m.subMap(k(20), k(80)).forEach((key, value) -> {
                count();
                seen.add(key);
                if (key.id() == 30) {
                    drop(10, 30, 40, 80);
                }
            });
            return "kept ones once each " + among(seen, 20, 30, 50, 60, 70);
        });
        fill();
        show("replaceAll, the function removes keys ahead and behind", () -> {
            m.replaceAll((key, value) -> {
                count();
                if (key.id() == 30) {
                    drop(10, 40, 50);
                }
                return v(value + "'");
            });
            return "returned";
        });
        fill();
        applied[0] = 0;
        show("replaceAll, the function removes the mapping it is given", () -> {
            m.replaceAll((key, value) -> {
                count();
                applied[0]++;
                if (key.id() == 30) {
                    m.remove(key);
                }
                return v(value + "'");
            });
            return "after " + applied[0];
        });
        fill();
        applied[0] = 0;
        show("replaceAll, the function first replaces the value it is given", () -> {
            m.replaceAll((key, value) -> {
                count();
                if (key.id() == 30 && applied[0]++ == 0) {
                    m.put(key, v("inside"));
                }
                return v(value + "'");
            });
            return "after " + applied[0];
        });
        fill();
        show("replaceAll, the function throws", () -> {
            m.replaceAll((key, value) -> {
                count();
                if (key.id() == 30) {
                    drop(90);
                    throw new Refusal();
                }
                return v(value + "'");
            });
            return "returned";
        });
        fill();
        show("a range's replaceAll, the function removes keys", () -> {
            m.subMap(k(20), k(80)).replaceAll((key, value) -> {
                count();
                if (key.id() == 30) {
                    drop(10, 40, 80);
                }
                return v(value + "'");
            });
            return "returned";
        });
        fill();
        show("a range's compute, the function removes other keys", () -> m.subMap(k(20), k(80)).compute(k(50), (key, old) -> {
            count();
            drop(40, 60);
            return v(old + "!");
        }));
        fill();
        show("a range's merge, the function removes other keys", () -> m.subMap(k(20), k(80)).merge(k(50), v("+"), (a, b) -> {
            count();
            drop(40, 60);
            return v(a.name + b.name);
        }));
        fill();
        show("a range's computeIfAbsent, the function removes other keys", () -> m.subMap(k(20), k(80)).computeIfAbsent(k(55), key -> {
            count();
            drop(40, 60);
            return v("new");
        }));
        fill();
        show("keySet().removeIf, the test removes keys ahead and behind", () -> m.keySet().removeIf(key -> {
            count();
            if (key.id() == 30) {
                drop(10, 40, 50);
                give(5);
            }
            return key.id() == 30 || key.id() == 70;
        }));
        fill();
        show("keySet().removeIf, the test removes the key it is given", () -> m.keySet().removeIf(key -> {
            count();
            if (key.id() == 30) {
                drop(30);
            }
            return key.id() == 70;
        }));
        fill();
        show("values().removeIf, the test removes keys ahead and behind", () -> m.values().removeIf(value -> {
            count();
            if (value.name.equals("v30")) {
                drop(10, 40, 50);
            }
            return value.name.equals("v30") || value.name.equals("v70");
        }));
        fill();
        show("entrySet().removeIf, the test removes keys ahead and behind", () -> m.entrySet().removeIf(e -> {
            count();
            if (e.getKey().id() == 30) {
                drop(10, 40, 50);
            }
            return e.getKey().id() == 30 || e.getKey().id() == 70;
        }));
        fill();
        show("removeIf, the test throws", () -> m.keySet().removeIf(key -> {
            count();
            if (key.id() == 30) {
                throw new Refusal();
            }
            return true;
        }));
        fill();
        show("a set's removeIf and forEach", () -> {
            ConcurrentSkipListSet<K> set = new ConcurrentSkipListSet<>(m.keySet());
            boolean removed = set.removeIf(key -> {
                count();
                if (key.id() == 30) {
                    set.remove(k(10));
                    set.remove(k(40));
                    set.add(k(5));
                }
                return key.id() == 30 || key.id() == 70;
            });
            List<K> seen = new ArrayList<>();
            set.forEach(key -> {
                count();
                seen.add(key);
                set.remove(k(60));
                set.remove(k(5));
            });
            return removed + " " + set + " " + set.size() + " kept ones once each " + among(seen, 20, 50, 80, 90);
        });
    }

    /** A collection of keys whose iterator first runs a change. */
    static Collection<K> changing(Runnable change, int... ids) {
        List<K> keys = new ArrayList<>();
        for (int id : ids) {
            keys.add(k(id));
        }
        return new AbstractCollection<>() {
            @Override
            public Iterator<K> iterator() {
                change.run();
                return keys.iterator();
            }

            @Override
            public int size() {
                return keys.size();
            }

            @Override
            public boolean contains(Object o) {
                change.run();
                return o instanceof K key && has(ids, key.id());
            }
        };
    }

    static boolean has(int[] ids, int id) {
        for (int each : ids) {
            if (each == id) {
                return true;
            }
        }
        return false;
    }

    static ConcurrentSkipListSet<K> s;

    static void showSet(String label, Supplier<Object> call) {
        String outcome = outcome(call);
        List<K> keys = new ArrayList<>(s);
        boolean whole = keys.size() == s.size();
        for (int i = 0; i < keys.size(); i++) {
            whole &= s.contains(keys.get(i)) && (i == 0 || keys.get(i - 1).id() < keys.get(i).id());
        }
        calls = 0;
        System.out.println("  " + label + ": " + outcome + " " + s + " " + s.size() + (whole ? "" : " NOT WHOLE"));
    }

    static void fillSet() {
        s = new ConcurrentSkipListSet<>();
        for (int id = 10; id <= 90; id += 10) {
            s.add(k(id));
        }
    }

    static void arguments() {
        System.out.println("an argument changes the map or the set");
        fill();
        show("putAll, the map's entries remove and add", () -> {
            Map<K, V> source = new AbstractMap<>() {
                @Override
                public Set<Map.Entry<K, V>> entrySet() {
                    drop(10, 20);
                    give(15);
                    return Set.of(Map.entry(k(20), v("put")));
                }
            };
            m.putAll(source);
            return "returned";
        });
        fill();
        show("putAll of the map itself", () -> {
            m.putAll(m);
            return "returned";
        });
        fill();
        show("putAll of its own descending map and of a range", () -> {
            m.putAll(m.descendingMap());
            m.headMap(k(50)).putAll(m.headMap(k(30)));
            return "returned";
        });
        fill();
        show("putAll, the map throws part way", () -> {
            Map<K, V> source = new AbstractMap<>() {
                @Override
                public Set<Map.Entry<K, V>> entrySet() {
                    return new AbstractSet<>() {
                        @Override
                        public Iterator<Map.Entry<K, V>> iterator() {
                            Iterator<Map.Entry<K, V>> two = List.of(Map.entry(k(1), v("one")), Map.entry(k(2), v("two"))).iterator();
                            return new Iterator<>() {
                                @Override
                                public boolean hasNext() {
                                    return true;
                                }

                                @Override
                                public Map.Entry<K, V> next() {
                                    if (!two.hasNext()) {
                                        throw new Refusal();
                                    }
                                    return two.next();
                                }
                            };
                        }

                        @Override
                        public int size() {
                            return 3;
                        }
                    };
                }
            };
            m.putAll(source);
            return "returned";
        });
        fill();
        show("a new map of a map that changes this one", () -> {
            Map<K, V> source = new AbstractMap<>() {
                @Override
                public Set<Map.Entry<K, V>> entrySet() {
                    drop(10);
                    return Set.of(Map.entry(k(20), v("put")));
                }
            };
            return new ConcurrentSkipListMap<>(source);
        });
        fill();
        show("keySet().removeAll, the collection removes and adds", () -> m.keySet().removeAll(changing(() -> {
            drop(20, 80);
            give(85);
        }, 20, 30, 40)));
        fill();
        show("keySet().retainAll, the collection removes and adds", () -> m.keySet().retainAll(changing(() -> {
            drop(90);
            give(85);
        }, 20, 30, 40, 85, 90)));
        fill();
        show("keySet().containsAll, the collection removes", () -> m.keySet().containsAll(changing(() -> drop(20), 30, 40)));
        fill();
        show("keySet().removeAll of the key set", () -> m.keySet().removeAll(m.keySet()));
        fill();
        show("keySet().retainAll of a range's key set", () -> m.keySet().retainAll(m.subMap(k(30), k(60)).keySet()));
        fill();
        show("a range's keySet().removeAll of the descending key set",
                () -> m.subMap(k(30), k(60)).keySet().removeAll(m.descendingKeySet()));
        fill();
        show("values().removeAll of the values", () -> m.values().removeAll(m.values()));
        fill();
        show("entrySet().retainAll of a range's entry set", () -> m.entrySet().retainAll(m.tailMap(k(70)).entrySet()));

        fillSet();
        showSet("addAll, the collection removes and adds", () -> s.addAll(changing(() -> {
            s.remove(k(10));
            s.add(k(15));
        }, 20, 25)));
        fillSet();
        showSet("addAll of the set and of its descending set", () -> s.addAll(s) + " " + s.addAll(s.descendingSet()));
        fillSet();
        showSet("a range's addAll of the set", () -> s.subSet(k(20), k(50)).addAll(s));
        fillSet();
        showSet("a range's addAll of the range", () -> s.subSet(k(20), k(50)).addAll(s.subSet(k(30), k(50))));
        fillSet();
        showSet("removeAll, the collection removes and adds", () -> s.removeAll(changing(() -> {
            s.remove(k(10));
            s.add(k(15));
        }, 20, 25)));
        fillSet();
        showSet("removeAll of the set", () -> s.removeAll(s));
        fillSet();
        showSet("removeAll of its descending set", () -> s.removeAll(s.descendingSet()));
        fillSet();
        showSet("a range's removeAll of the set", () -> s.subSet(k(20), k(50)).removeAll(s));
        fillSet();
        showSet("removeAll of a range", () -> s.removeAll(s.subSet(k(20), k(50))));
        fillSet();
        showSet("retainAll, the collection removes and adds", () -> s.retainAll(changing(() -> {
            s.remove(k(90));
            s.add(k(85));
        }, 20, 30, 85, 90)));
        fillSet();
        showSet("retainAll of a range", () -> s.retainAll(s.subSet(k(20), k(50))));
        fillSet();
        showSet("containsAll, the collection removes", () -> s.containsAll(changing(() -> s.remove(k(20)), 30, 40)));
        fillSet();
        showSet("equals, the other set removes from this one", () -> {
            s.equals(new AbstractSet<K>() {
                @Override
                public Iterator<K> iterator() {
                    s.remove(k(10));
                    return List.of(k(20), k(30)).iterator();
                }

                @Override
                public int size() {
                    s.remove(k(90));
                    return 2;
                }

                @Override
                public boolean contains(Object o) {
                    s.remove(k(50));
                    return true;
                }
            });
            return "returned";
        });
        fillSet();
        showSet("a new set of a collection that changes this one",
                () -> new ConcurrentSkipListSet<>(changing(() -> s.remove(k(10)), 3, 1, 2)));
        fillSet();
        showSet("a new set of this set and of a range", () -> new ConcurrentSkipListSet<>(s) + " "
                + new ConcurrentSkipListSet<>(s.descendingSet()) + " " + new ConcurrentSkipListSet<>(s.headSet(k(30))));
    }

    /** A key whose toString runs a change, once. */
    record Loud(int id) implements Comparable<Loud> {
        static Runnable during;

        @Override
        public int compareTo(Loud other) {
            return Integer.compare(id, other.id);
        }

        @Override
        public String toString() {
            count();
            Runnable once = during;
            during = null;
            if (once != null) {
                once.run();
            }
            return "L" + id;
        }
    }

    static void texts() {
        System.out.println("toString changes the map");
        ConcurrentSkipListMap<Loud, String> loud = new ConcurrentSkipListMap<>();
        for (int id = 1; id <= 5; id++) {
            loud.put(new Loud(id), "v" + id);
        }
        Loud.during = () -> {
            loud.remove(new Loud(2));
            loud.remove(new Loud(3));
        };
        System.out.println("  the map, keys ahead removed: " + outcome(() -> loud.toString().endsWith("L4=v4, L5=v5}")) + " " + loud.size());
        Loud.during = loud::clear;
        System.out.println("  the key set, everything removed: " + outcome(() -> loud.keySet().toString().startsWith("[L4")) + " " + loud.size());
        loud.put(new Loud(1), "v1");
        loud.put(new Loud(2), "v2");
        Loud.during = () -> {
            throw new Refusal();
        };
        System.out.println("  the entry set, it throws: " + outcome(() -> loud.entrySet().toString()) + " " + loud);
    }

    static void iterations() {
        System.out.println("changes during an iteration");
        fill();
        show("the next key removed", () -> {
            Iterator<K> it = m.keySet().iterator();
            it.next();
            boolean promised = it.hasNext();
            drop(20);
            return promised + " " + it.next() + " " + it.next();
        });
        fill();
        show("the next mapping's value replaced", () -> {
            Iterator<Map.Entry<K, V>> it = m.entrySet().iterator();
            it.next();
            m.put(k(30), v("new"));
            it.next();
            return it.next();
        });
        fill();
        show("everything removed", () -> {
            Iterator<V> it = m.values().iterator();
            it.next();
            boolean promised = it.hasNext();
            m.clear();
            V given = it.next();
            give(95);
            int more = 0;
            while (it.hasNext()) {
                count();
                more += it.next().name.equals("n95") ? 0 : 1;
            }
            return promised + " " + given + " " + more;
        });
        fill();
        show("keys removed and added on both sides", () -> {
            List<K> seen = new ArrayList<>();
            Iterator<K> it = m.keySet().iterator();
            seen.add(it.next());
            seen.add(it.next());
            drop(10, 20, 40, 50);
            give(5, 25, 45);
            seen.add(it.next());
            drop(60, 90);
            while (it.hasNext()) {
                count();
                seen.add(it.next());
            }
            return "kept ones once each " + among(seen, 10, 20, 30, 70, 80);
        });
        fill();
        show("a descending iteration, keys removed and added on both sides", () -> {
            List<K> seen = new ArrayList<>();
            Iterator<K> it = m.descendingKeySet().iterator();
            seen.add(it.next());
            seen.add(it.next());
            drop(90, 80, 60, 50);
            give(95, 75, 55);
            seen.add(it.next());
            drop(40, 10);
            while (it.hasNext()) {
                count();
                seen.add(it.next());
            }
            return "kept ones once each " + among(seen, 90, 80, 70, 30, 20);
        });
        fill();
        show("an iterator's remove of a key already removed", () -> {
            Iterator<K> it = m.keySet().iterator();
            it.next();
            drop(10);
            it.remove();
            return it.next();
        });
        fill();
        show("an iterator's remove of a key removed and mapped again", () -> {
            Iterator<K> it = m.keySet().iterator();
            it.next();
            drop(10);
            give(10);
            it.remove();
            return it.next();
        });
        fill();
        show("an iterator's remove of a key whose value was replaced", () -> {
            Iterator<Map.Entry<K, V>> it = m.entrySet().iterator();
            Map.Entry<K, V> given = it.next();
            give(10);
            it.remove();
            return given;
        });
        fill();
        show("two iterators that both remove", () -> {
            Iterator<K> one = m.keySet().iterator();
            Iterator<K> two = m.navigableKeySet().descendingIterator();
            StringBuilder sb = new StringBuilder();
            while (one.hasNext() && two.hasNext()) {
                count();
                sb.append(one.next());
                one.remove();
                sb.append(two.next());
                two.remove();
            }
            return sb.length() > 0;
        });
        fill();
        show("a spliterator, the action removes keys ahead and behind", () -> {
            List<K> seen = new ArrayList<>();
            Spliterator<K> keys = m.keySet().spliterator();
            keys.tryAdvance(seen::add);
            keys.tryAdvance(key -> {
                seen.add(key);
                drop(10, 20, 30, 40);
            });
            keys.forEachRemaining(key -> {
                count();
                seen.add(key);
                drop(70, 60);
                give(55);
            });
            return "kept ones once each " + among(seen, 10, 20, 50, 80, 90) + " " + keys.tryAdvance(seen::add);
        });
        fill();
        show("a spliterator split after keys were removed", () -> {
            Spliterator<Map.Entry<K, V>> rest = m.entrySet().spliterator();
            List<Map.Entry<K, V>> seen = new ArrayList<>();
            rest.tryAdvance(seen::add);
            drop(10, 20, 30);
            Spliterator<Map.Entry<K, V>> prefix = rest.trySplit();
            drop(50, 80);
            if (prefix != null) {
                prefix.forEachRemaining(seen::add);
            }
            rest.forEachRemaining(seen::add);
            return "kept ones once each " + among(seen, 10, 40, 60, 70, 90);
        });
        fill();
        show("a stream, the action removes keys", () -> {
            List<K> seen = new ArrayList<>();
            m.keySet().stream().filter(key -> key.id() != 20).forEach(key -> {
                count();
                seen.add(key);
                drop(key.id() + 20);
            });
            return "kept ones once each " + among(seen, 10, 30, 50, 70, 90);
        });
        fill();
        show("a set's iteration and its descending one", () -> {
            ConcurrentSkipListSet<K> set = new ConcurrentSkipListSet<>(m.keySet());
            List<K> seen = new ArrayList<>();
            for (K key : set) {
                count();
                seen.add(key);
                set.remove(k(key.id() + 10));
                set.add(k(key.id() - 5));
            }
            List<K> down = new ArrayList<>();
            NavigableSet<K> descending = set.descendingSet();
            for (K key : descending) {
                count();
                down.add(key);
                set.remove(k(key.id() - 25));
            }
            return seen + " " + down + " " + set;
        });
    }

    /**
     * Seeded calls on a map whose comparator, at each of the first comparisons of a call, puts in
     * or takes out another key, so a search goes on in a map that is no longer the one it began
     * in. A TreeMap takes the same changes. What a call on one key returns must be what the
     * TreeMap says of that key, and a neighbour or an iteration must fit the keys the call's own
     * comparisons left alone.
     */
    static void changesInsideComparisons(long seed) {
        final int keys = 120;
        java.util.Random random = new java.util.Random(seed);
        java.util.TreeMap<Integer, Integer> model = new java.util.TreeMap<>();
        List<ConcurrentSkipListMap<Integer, Integer>> made = new ArrayList<>();
        boolean[] changing = {false};
        int[] changesLeft = {0};
        int[] about = {-1};
        boolean[] touched = new boolean[keys];
        boolean[] right = {true};
        Comparator<Integer> order = (a, b) -> {
            count();
            if (!changing[0] && changesLeft[0] > 0) {
                changing[0] = true;
                changesLeft[0]--;
                try {
                    Integer key = random.nextInt(keys);
                    if (key != about[0]) {
                        touched[key] = true;
                        ConcurrentSkipListMap<Integer, Integer> map = made.get(0);
                        Integer had = model.remove(key);
                        if (had != null) {
                            right[0] &= had.equals(map.remove(key));
                        } else {
                            model.put(key, -key);
                            right[0] &= map.put(key, -key) == null;
                        }
                    }
                } finally {
                    changing[0] = false;
                }
            }
            return Integer.compare(a, b);
        };
        ConcurrentSkipListMap<Integer, Integer> map = new ConcurrentSkipListMap<>(order);
        made.add(map);
        boolean equal = true;
        for (int round = 0; round < 1500; round++) {
            Integer key = random.nextInt(keys);
            Integer value = round;
            for (int i = 0; i < keys; i++) {
                touched[i] = false;
            }
            calls = 0;
            int op = random.nextInt(10);
            about[0] = op < 6 ? key : -1;
            changesLeft[0] = random.nextInt(op == 9 ? 40 : 9);
            switch (op) {
                case 0, 1 -> {
                    Integer had = map.put(key, value);
                    changesLeft[0] = 0;
                    right[0] &= java.util.Objects.equals(had, model.put(key, value));
                }
                case 2, 3 -> {
                    Integer had = map.remove(key);
                    changesLeft[0] = 0;
                    right[0] &= java.util.Objects.equals(had, model.remove(key));
                }
                case 4 -> {
                    Integer got = map.get(key);
                    changesLeft[0] = 0;
                    right[0] &= java.util.Objects.equals(got, model.get(key));
                }
                case 5 -> {
                    Integer had = map.putIfAbsent(key, value);
                    changesLeft[0] = 0;
                    right[0] &= java.util.Objects.equals(had, model.putIfAbsent(key, value));
                }
                case 6, 7 -> {
                    boolean up = op == 6;
                    Integer near = up ? map.ceilingKey(key) : map.lowerKey(key);
                    changesLeft[0] = 0;
                    right[0] &= near == null || (up ? near >= key : near < key);
                    right[0] &= near == null || touched[near] || model.containsKey(near);
                    // No key that stayed lies nearer.
                    for (Integer stayed : up ? model.tailMap(key, true).keySet() : model.headMap(key, false).descendingKeySet()) {
                        if (near != null && (up ? stayed >= near : stayed <= near)) {
                            break;
                        }
                        right[0] &= touched[stayed];
                    }
                }
                case 8 -> {
                    int from = Math.min(key, keys / 2);
                    ConcurrentNavigableMap<Integer, Integer> range = map.subMap(from, true, from + 30, false);
                    int size = range.size();
                    Map.Entry<Integer, Integer> first = range.firstEntry();
                    changesLeft[0] = 0;
                    int stayed = 0;
                    int changed = 0;
                    for (int i = from; i < from + 30; i++) {
                        stayed += !touched[i] && model.containsKey(i) ? 1 : 0;
                        changed += touched[i] ? 1 : 0;
                    }
                    right[0] &= size >= stayed && size <= stayed + changed;
                    right[0] &= first == null ? stayed == 0 : first.getKey() >= from && first.getKey() < from + 30;
                }
                default -> {
                    boolean down = random.nextBoolean();
                    Integer before = null;
                    boolean[] given = new boolean[keys];
                    for (Integer seen : down ? map.descendingKeySet() : map.keySet()) {
                        count();
                        right[0] &= before == null || (down ? seen < before : seen > before);
                        right[0] &= touched[seen] || model.containsKey(seen);
                        given[seen] = true;
                        before = seen;
                    }
                    changesLeft[0] = 0;
                    for (Integer stayed : model.keySet()) {
                        right[0] &= touched[stayed] || given[stayed];
                    }
                }
            }
            if (round % 50 == 0) {
                equal &= map.toString().equals(model.toString()) && map.size() == model.size()
                        && map.descendingMap().toString().equals(model.descendingMap().toString());
            }
        }
        calls = 0;
        System.out.println("  seed " + seed + ": every result fits " + right[0] + ", the map is the TreeMap's " + equal);
    }

    static ConcurrentSkipListMap<Integer, String> tested;
    static boolean changed;

    /** Runs the change the first time a case asks. */
    static void once(Runnable change) {
        count();
        if (!changed) {
            changed = true;
            change.run();
        }
    }

    static void decided(String label, Supplier<Object> call) {
        tested = new ConcurrentSkipListMap<>();
        tested.put(1, "old");
        tested.put(2, "b");
        tested.put(3, "c");
        changed = false;
        System.out.println("  " + label + ": " + outcome(call) + " " + tested + " " + tested.size());
    }

    /**
     * A collection that holds what the test accepts, has nothing to iterate, and reports more
     * elements than any view here has, so a bulk call asks it about each of the view's own.
     */
    static Collection<Object> holding(java.util.function.Predicate<Object> test) {
        return new AbstractCollection<>() {
            @Override
            public Iterator<Object> iterator() {
                return List.of().iterator();
            }

            @Override
            public int size() {
                return 100;
            }

            @Override
            public boolean contains(Object o) {
                return test.test(o);
            }
        };
    }

    /**
     * A test, a function or a collection is asked about the mapping of key 1 and gives that same
     * key another value, or removes it, before it answers. What it answered about is gone, so a
     * view of values or entries leaves the new mapping alone and reports no removal; a view of
     * keys was asked about the key, which is still the one it removes.
     */
    static void theSameKey(String name,
            java.util.function.Function<ConcurrentSkipListMap<Integer, String>, ConcurrentNavigableMap<Integer, String>> of) {
        System.out.println("a callback changes the mapping it is asked about, " + name);
        String[] how = {"gives the key another value", "removes the key and maps it again", "removes the key"};
        for (int kind = 0; kind < how.length; kind++) {
            int k = kind;
            Runnable change = () -> {
                if (k != 0) {
                    tested.remove(1);
                }
                if (k != 2) {
                    tested.put(1, "keep");
                }
            };
            String during = ", the test " + how[kind];
            decided("values().removeIf" + during, () -> of.apply(tested).values().removeIf(v -> {
                if (v.equals("old")) {
                    once(change);
                }
                return v.equals("old");
            }));
            decided("entrySet().removeIf" + during, () -> of.apply(tested).entrySet().removeIf(e -> {
                if (e.getKey() == 1) {
                    once(change);
                }
                return e.getKey() == 1;
            }));
            decided("keySet().removeIf" + during, () -> of.apply(tested).keySet().removeIf(key -> {
                if (key == 1) {
                    once(change);
                }
                return key == 1;
            }));
            decided("keySet().removeAll" + during, () -> of.apply(tested).keySet().removeAll(holding(o -> {
                if (o.equals(1)) {
                    once(change);
                }
                return o.equals(1);
            })));
            decided("keySet().retainAll" + during, () -> of.apply(tested).keySet().retainAll(holding(o -> {
                if (o.equals(1)) {
                    once(change);
                }
                return !o.equals(1);
            })));
            decided("sequencedValues().removeIf" + during, () -> of.apply(tested).sequencedValues().removeIf(v -> {
                if (v.equals("old")) {
                    once(change);
                }
                return v.equals("old");
            }));
            decided("sequencedValues().reversed().removeIf" + during,
                    () -> of.apply(tested).sequencedValues().reversed().removeIf(v -> {
                        if (v.equals("old")) {
                            once(change);
                        }
                        return v.equals("old");
                    }));
            decided("sequencedEntrySet().removeIf" + during, () -> of.apply(tested).sequencedEntrySet().removeIf(e -> {
                if (e.getKey() == 1) {
                    once(change);
                }
                return e.getKey() == 1;
            }));
            decided("sequencedKeySet().removeIf" + during, () -> of.apply(tested).sequencedKeySet().removeIf(key -> {
                if (key == 1) {
                    once(change);
                }
                return key == 1;
            }));
            decided("replaceAll" + during, () -> {
                of.apply(tested).replaceAll((key, v) -> {
                    if (key == 1) {
                        once(change);
                    }
                    return v + "'";
                });
                return "returned";
            });
            decided("forEach then entrySet().remove of what it saw" + during, () -> {
                List<Map.Entry<Integer, String>> seen = new ArrayList<>(of.apply(tested).entrySet());
                change.run();
                boolean removed = false;
                for (Map.Entry<Integer, String> e : seen) {
                    count();
                    removed |= e.getKey() == 1 && of.apply(tested).entrySet().remove(e);
                }
                return removed;
            });
        }
        decided("values().removeIf, the test gives the key an equal value", () -> of.apply(tested).values().removeIf(v -> {
            if (v.equals("old")) {
                once(() -> tested.put(1, new String("old")));
            }
            return v.equals("old");
        }));
        decided("entrySet().removeIf, the test gives the key an equal value", () -> of.apply(tested).entrySet().removeIf(e -> {
            if (e.getKey() == 1) {
                once(() -> tested.put(1, new String("old")));
            }
            return e.getKey() == 1;
        }));
        decided("values().removeIf, the test changes another key", () -> of.apply(tested).values().removeIf(v -> {
            if (v.equals("old")) {
                once(() -> tested.put(2, "other"));
            }
            return v.equals("old") || v.equals("b");
        }));
        decided("values().removeAll and retainAll, nothing changes", () -> of.apply(tested).values().removeAll(List.of("old"))
                + " " + of.apply(tested).values().retainAll(List.of("b", "none")) + " "
                + of.apply(tested).entrySet().removeAll(List.of(Map.entry(2, "other"))) + " "
                + of.apply(tested).entrySet().retainAll(List.of(Map.entry(3, "c"))));
    }

    static void theSameElement() {
        System.out.println("a test changes the element it is asked about");
        for (int kind = 0; kind < 2; kind++) {
            boolean again = kind == 0;
            ConcurrentSkipListSet<Integer> set = new ConcurrentSkipListSet<>(List.of(1, 2, 3));
            changed = false;
            String removed = outcome(() -> set.removeIf(e -> {
                if (e == 1) {
                    once(() -> {
                        set.remove(1);
                        if (again) {
                            set.add(1);
                        }
                    });
                }
                return e == 1;
            }));
            System.out.println("  removeIf, the test removes the element" + (again ? " and adds it again" : "") + ": "
                    + removed + " " + set + " " + set.size());
        }
    }

    public static void main(String[] args) {
        theSameKey("the map", map -> map);
        theSameKey("a range", map -> map.headMap(3));
        theSameKey("the descending map", ConcurrentSkipListMap::descendingMap);
        theSameElement();
        System.out.println("seeded changes inside comparisons");
        changesInsideComparisons(341);
        changesInsideComparisons(20261215);
        comparisons();
        comparators();
        equalities();
        functions();
        arguments();
        texts();
        iterations();
        unlikeMaps();
    }

    /** equals with maps that hold other keys to be one, hold null, or throw. */
    static void unlikeMaps() {
        System.out.println("equals with unlike maps");
        ConcurrentSkipListMap<String, String> plain = new ConcurrentSkipListMap<>(java.util.Map.of("a", "v"));
        java.util.TreeMap<String, String> ignoringCase = new java.util.TreeMap<>(String.CASE_INSENSITIVE_ORDER);
        ignoringCase.put("A", "v");
        System.out.println("  other ignores case: " + plain.equals(ignoringCase) + ", a range "
                + plain.tailMap("").equals(ignoringCase));
        HashMap<Object, Object> other = new HashMap<>();
        other.put("a", null);
        System.out.println("  other holds null: " + plain.equals(other));
        other.clear();
        other.put(1, "v");
        System.out.println("  other has a key of another type: " + plain.equals(other));
        other.clear();
        other.put(null, "v");
        System.out.println("  other has a null key: " + plain.equals(other));
        for (RuntimeException thrown : new RuntimeException[] {new ClassCastException("cast"),
                new NullPointerException("null"), new IllegalStateException("state")}) {
            Map<Object, Object> throwing = new AbstractMap<>() {
                @Override
                public Set<Map.Entry<Object, Object>> entrySet() {
                    throw thrown;
                }
            };
            try {
                System.out.println("  entrySet throws " + thrown.getMessage() + ": " + plain.equals(throwing));
            } catch (IllegalStateException e) {
                System.out.println("  entrySet throws " + thrown.getMessage() + ": thrown");
            }
        }
    }
}
