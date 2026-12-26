import java.util.TreeMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.locks.LockSupport;

/**
 * Threads use one ConcurrentHashMap while a compute function, or a key's or value's equals,
 * yields. A compute is atomic, so another thread's write of the same key comes after it; a get
 * reflects the last completed update; a second computeIfAbsent of the key waits for the first; a
 * put whose key's equals yields leaves one entry; computations of different keys by different threads do not
 * see each other as recursive, and may end in any order; a conditional remove is atomic; and a
 * lookup finds its key while another thread grows the table. A put waits for a computation of its
 * key that began while its key's equals yielded. A search ends when every comparison writes
 * another key, and a key's equals that adds to the map or grows it during a search leaves no key
 * twice. Each step waits for the state it needs, so the output depends only on what the API
 * documentation specifies.
 */
public class ConcurrentMapYields {
    static volatile boolean inside;

    static void pause(int yields) {
        inside = true;
        for (int i = 0; i < yields; i++) {
            Thread.yield();
        }
    }

    static void untilInside() {
        while (!inside) {
            Thread.yield();
        }
        inside = false;
    }

    /** A key or value whose equals yields once when armed. */
    static final class Slow {
        static volatile boolean armed;
        final String name;

        Slow(String name) {
            this.name = name;
        }

        @Override
        public boolean equals(Object o) {
            if (armed) {
                armed = false;
                pause(100);
            }
            return o instanceof Slow s && s.name.equals(name);
        }

        @Override
        public int hashCode() {
            return 7;
        }

        @Override
        public String toString() {
            return name;
        }
    }

    static void sameKeyWaits() throws InterruptedException {
        System.out.println("a write of the key being computed comes after the computation");
        ConcurrentHashMap<String, String> map = new ConcurrentHashMap<>();
        Thread a = Thread.ofVirtual().start(() -> {
            String v = map.computeIfAbsent("k", k -> {
                pause(100);
                return "computed";
            });
            System.out.println("  a computed " + v);
        });
        untilInside();
        System.out.println("  get while computing: " + map.get("k"));
        Thread b = Thread.ofVirtual().start(() -> System.out.println("  b put replaced " + map.put("k", "b")));
        a.join();
        b.join();
        System.out.println("  final " + map);
    }

    static void secondComputeWaits() throws InterruptedException {
        System.out.println("a second computeIfAbsent of the key waits and takes the first result");
        ConcurrentHashMap<String, String> map = new ConcurrentHashMap<>();
        Thread a = Thread.ofVirtual().start(() -> map.computeIfAbsent("j", k -> {
            pause(100);
            return "first";
        }));
        untilInside();
        boolean[] ran = new boolean[1];
        Thread c = Thread.ofVirtual().start(() -> {
            String v = map.computeIfAbsent("j", k -> {
                ran[0] = true;
                return "second";
            });
            System.out.println("  c got " + v + ", its function ran " + ran[0]);
        });
        a.join();
        c.join();
    }

    static void keyEqualsYields() throws InterruptedException {
        System.out.println("a put whose key's equals yields while another thread puts the same key");
        ConcurrentHashMap<Slow, String> map = new ConcurrentHashMap<>();
        map.put(new Slow("other"), "o");
        Slow.armed = true;
        Thread a = Thread.ofVirtual().start(() -> map.put(new Slow("k"), "a"));
        untilInside();
        Thread b = Thread.ofVirtual().start(() -> map.put(new Slow("k"), "b"));
        a.join();
        b.join();
        String v = map.get(new Slow("k"));
        System.out.println("  size " + map.size() + ", value is a or b " + (v.equals("a") || v.equals("b")));
    }

    static void differentKeys() throws InterruptedException {
        System.out.println("computations of different keys end in either order");
        ConcurrentHashMap<String, Integer> map = new ConcurrentHashMap<>();
        Thread a = Thread.ofVirtual().start(() -> {
            try {
                map.compute("long", (k, v) -> {
                    pause(200);
                    return 1;
                });
            } catch (IllegalStateException e) {
                System.out.println("  a threw " + e.getMessage());
            }
        });
        untilInside();
        Thread b = Thread.ofVirtual().start(() -> {
            try {
                map.merge("short", 2, Integer::sum);
                map.computeIfPresent("short", (k, v) -> {
                    pause(5);
                    return v + 1;
                });
            } catch (IllegalStateException e) {
                System.out.println("  b threw " + e.getMessage());
            }
        });
        a.join();
        b.join();
        System.out.println("  final " + new TreeMap<>(map));
    }

    static void conditionalRemove() throws InterruptedException {
        System.out.println("a conditional remove is atomic while the value's equals yields");
        ConcurrentHashMap<String, Slow> map = new ConcurrentHashMap<>();
        map.put("k", new Slow("v"));
        Slow.armed = true;
        Thread a = Thread.ofVirtual().start(() -> System.out.println("  a removed " + map.remove("k", new Slow("v"))));
        untilInside();
        Thread b = Thread.ofVirtual().start(() -> System.out.println("  b replace found " + map.replace("k", new Slow("w"))));
        a.join();
        b.join();
        System.out.println("  final " + map);
    }

    static void lookupDuringGrowth() throws InterruptedException {
        System.out.println("a lookup finds its key while another thread grows the table");
        ConcurrentHashMap<Object, String> map = new ConcurrentHashMap<>();
        map.put(new Slow("k"), "v");
        Slow.armed = true;
        Thread a = Thread.ofVirtual().start(() -> System.out.println("  a got " + map.get(new Slow("k"))));
        untilInside();
        Thread b = Thread.ofVirtual().start(() -> {
            for (int i = 0; i < 200; i++) {
                map.put("key" + i, "x");
            }
        });
        a.join();
        b.join();
        System.out.println("  size " + map.size());
    }

    static volatile boolean release;

    static void computationDuringSearch(boolean unrelated) throws InterruptedException {
        System.out.println("a put whose key's equals yields while another thread begins computing the key"
                + (unrelated ? ", a key of another hash being computed already" : ""));
        ConcurrentHashMap<Object, String> map = new ConcurrentHashMap<>();
        map.put(new Slow("other"), "o");
        release = false;
        Thread held = Thread.ofVirtual().start(() -> {
            if (unrelated) {
                map.computeIfAbsent("unrelated", k -> {
                    inside = true;
                    while (!release) {
                        LockSupport.park();
                    }
                    return "u";
                });
            }
        });
        if (unrelated) {
            untilInside();
        }
        Slow.armed = true;
        Thread a = Thread.ofVirtual().start(() -> map.put(new Slow("k"), "a"));
        untilInside();
        Thread b = Thread.ofVirtual().start(() -> map.computeIfAbsent(new Slow("k"), k -> {
            for (int i = 0; i < 300; i++) {
                Thread.yield();
            }
            return "b";
        }));
        a.join();
        b.join();
        release = true;
        LockSupport.unpark(held);
        held.join();
        System.out.println("  size " + map.size() + ", value " + map.get(new Slow("k")));
    }

    /** A key of one hash that runs an action in its next equals. Keys of a group are equal. */
    static final class Writing {
        final String group;
        final int hash;
        Runnable action;

        Writing(String group, int hash) {
            this.group = group;
            this.hash = hash;
        }

        @Override
        public boolean equals(Object o) {
            Runnable run = action;
            action = null;
            if (run != null) {
                run.run();
            }
            return o instanceof Writing w && w.group.equals(group);
        }

        @Override
        public int hashCode() {
            return hash;
        }
    }

    /** A key equal to group g's whose every comparison adds and removes a key of another bin. */
    static Writing busy(ConcurrentHashMap<Writing, String> map, String group) {
        Writing asked = new Writing(group, 7);
        asked.action = new Runnable() {
            @Override
            public void run() {
                Writing passing = new Writing("passing", 8);
                map.put(passing, "p");
                map.remove(passing);
                asked.action = this;
            }
        };
        return asked;
    }

    static void comparisonsThatWrite() {
        System.out.println("a search ends when every comparison writes another key");
        ConcurrentHashMap<Writing, String> map = new ConcurrentHashMap<>();
        map.put(new Writing("a", 7), "1");
        System.out.println("  get " + map.get(busy(map, "g")));
        System.out.println("  containsKey " + map.containsKey(busy(map, "g")));
        System.out.println("  replace " + map.replace(busy(map, "g"), "no"));
        System.out.println("  put " + map.put(busy(map, "g"), "2") + " then " + map.put(busy(map, "g"), "3"));
        System.out.println("  get " + map.get(busy(map, "g")));
        System.out.println("  computeIfAbsent " + map.computeIfAbsent(busy(map, "g"), k -> "no"));
        System.out.println("  remove " + map.remove(busy(map, "g")) + ", size " + map.size());
    }

    /** Group g's mappings by iteration, and whether one removal leaves the key. */
    static String unique(ConcurrentHashMap<Writing, String> map) {
        int mappings = 0;
        for (Writing k : map.keySet()) {
            if (k.group.equals("g")) {
                mappings++;
            }
        }
        map.remove(new Writing("g", 7));
        return "mappings " + mappings + ", left after removing " + map.containsKey(new Writing("g", 7));
    }

    static void addsDuringSearch() {
        System.out.println("an equals that adds keys during a search leaves no key twice");
        ConcurrentHashMap<Writing, String> map = new ConcurrentHashMap<>();
        map.put(new Writing("a", 7), "1");
        Writing asked = new Writing("g", 7);
        asked.action = () -> {
            map.put(new Writing("b", 7), "2");
            asked.action = () -> map.put(new Writing("g", 7), "old");
        };
        System.out.println("  put replaced " + map.put(asked, "new") + ", " + unique(map));

        System.out.println("an equals that grows the table during a search leaves no key twice");
        ConcurrentHashMap<Writing, String> grown = new ConcurrentHashMap<>();
        Writing last = new Writing("a", 7);
        grown.put(new Writing("g", 7), "old");
        grown.put(new Writing("x", 23), "1");
        grown.put(last, "2");
        Writing second = new Writing("g", 7);
        second.action = () -> {
            grown.remove(last);
            for (int i = 32; i < 43; i++) {
                grown.put(new Writing("z" + i, i), "z");
            }
        };
        grown.put(second, "new");
        System.out.println("  " + unique(grown));
    }

    /**
     * The key's equals empties the map and puts the key, while the key is looked for by each call
     * that may add it. The key is listed once. The JVM's map may count a mapping it does not list,
     * so no size or result is printed.
     */
    static void clearsAndPutsDuringSearch() {
        System.out.println("an equals that clears the map and puts the key leaves it listed once");
        String[] names = {"put", "putIfAbsent", "merge", "compute", "computeIfAbsent"};
        for (int call = 0; call < names.length; call++) {
            ConcurrentHashMap<Writing, String> map = new ConcurrentHashMap<>();
            map.put(new Writing("a", 7), "1");
            Writing key = new Writing("g", 7);
            key.action = () -> {
                map.clear();
                map.put(key, "inner");
            };
            switch (call) {
                case 0 -> map.put(key, "outer");
                case 1 -> map.putIfAbsent(key, "outer");
                case 2 -> map.merge(key, "outer", (x, y) -> x + y);
                case 3 -> map.compute(key, (k, v) -> "outer");
                default -> map.computeIfAbsent(key, k -> "outer");
            }
            System.out.println("  " + names[call] + ": " + unique(map));
        }
    }

    /**
     * The put's key is the stored object itself. While it compares another key, a second thread
     * removes that key and then this one. Either write may come first, but both cannot have found
     * the first value.
     */
    static void removedDuringSearch() throws InterruptedException {
        System.out.println("a put and a removal of its key that overlap take effect one after the other");
        ConcurrentHashMap<Writing, String> map = new ConcurrentHashMap<>();
        Writing held = new Writing("g", 7);
        Writing before = new Writing("x", 7);
        Writing after = new Writing("y", 7);
        map.put(before, "1");
        map.put(held, "old");
        map.put(after, "2");
        held.action = () -> pause(100);
        String[] replaced = new String[1];
        String[] removed = new String[1];
        Thread a = Thread.ofVirtual().start(() -> replaced[0] = map.put(held, "new"));
        untilInside();
        Thread b = Thread.ofVirtual().start(() -> {
            map.remove(before);
            map.remove(after);
            removed[0] = map.remove(held);
        });
        a.join();
        b.join();
        boolean putFirst = "old".equals(replaced[0]) && "new".equals(removed[0]) && !map.containsKey(held);
        boolean removalFirst = replaced[0] == null && "old".equals(removed[0]) && "new".equals(map.get(held));
        System.out.println("  one after the other " + (putFirst || removalFirst));
    }

    public static void main(String[] args) throws Exception {
        Thread.ofVirtual().start(() -> {
            try {
                sameKeyWaits();
                secondComputeWaits();
                keyEqualsYields();
                differentKeys();
                conditionalRemove();
                lookupDuringGrowth();
                computationDuringSearch(false);
                computationDuringSearch(true);
                comparisonsThatWrite();
                addsDuringSearch();
                clearsAndPutsDuringSearch();
                removedDuringSearch();
            } catch (InterruptedException e) {
                throw new RuntimeException(e);
            }
        }).join();
    }
}
