import java.util.*;

/**
 * A write of a Properties that waits, in hashCode(), in equals or in rehash(), while another thread
 * computes. Each writing operation runs against each computing one, for the written key, another
 * key of its hash code and one of another, held or not, with and without growth. The computation
 * ends during the wait, or its function runs on until the write has returned.
 *
 * <p>Without arguments in the environment, only what the JVM does not wait on forever runs, and the
 * outcomes are compared with it. With OVERLAP set, everything runs, and each case is checked for
 * what has to hold: each key held once, size() fitting the walk, a write of the key being computed
 * refused, and every key to be written and removed again.
 */
public class PropertiesWriteOverlap {
    static final String[] WRITES = {"put", "putIfAbsent", "computeIfAbsent", "compute", "merge", "putAll",
            "remove", "remove pair", "replace", "replace pair", "computeIfPresent"};
    static final String[] COMPUTES = {"computeIfAbsent", "compute", "computeIfPresent", "merge"};

    static Properties table;
    static int stage;
    static Thread writer;
    static String site;
    static boolean armed;

    static void await(int wanted) {
        while (stage < wanted) {
            try {
                table.wait();
            } catch (InterruptedException e) {
                throw new AssertionError(e);
            }
        }
    }

    static void reach(int reached) {
        stage = Math.max(stage, reached);
        table.notifyAll();
    }

    // Lets the computing thread go on, and waits until it lets the writer go on.
    static void pause(String at) {
        if (armed && at.equals(site) && Thread.currentThread() == writer) {
            armed = false;
            reach(1);
            await(2);
        }
    }

    static int compared;

    static final class K {
        final String name;
        final int hash;

        K(String name, int hash) {
            this.name = name;
            this.hash = hash;
        }

        @Override
        public int hashCode() {
            pause("hashCode");
            return hash;
        }

        @Override
        public boolean equals(Object other) {
            compared++;
            pause("equals");
            return other instanceof K k && k.name.equals(name);
        }

        @Override
        public String toString() {
            return name;
        }
    }

    static final class Table extends Properties {
        Runnable afterGrowth = () -> { };

        @Override
        protected void rehash() {
            pause("rehash");
            super.rehash();
            afterGrowth.run();
        }
    }

    static Object write(String write, Object key) {
        return switch (write) {
            case "put" -> table.put(key, "w");
            case "putIfAbsent" -> table.putIfAbsent(key, "w");
            case "computeIfAbsent" -> table.computeIfAbsent(key, k -> "w");
            case "compute" -> table.compute(key, (k, v) -> "w");
            case "merge" -> table.merge(key, "w", (a, b) -> a + "+w");
            case "putAll" -> {
                Map<Object, Object> source = new AbstractMap<>() {
                    @Override
                    public Set<Map.Entry<Object, Object>> entrySet() {
                        return Set.of(new AbstractMap.SimpleEntry<>(key, "w"));
                    }
                };
                table.putAll(source);
                yield null;
            }
            case "remove" -> table.remove(key);
            case "remove pair" -> table.remove(key, "old");
            case "replace" -> table.replace(key, "w");
            case "replace pair" -> table.replace(key, "old", "w");
            default -> table.computeIfPresent(key, (k, v) -> "w");
        };
    }

    static Object compute(String compute, Object key, Runnable inside) {
        return switch (compute) {
            case "computeIfAbsent" -> table.computeIfAbsent(key, k -> {
                inside.run();
                return "c";
            });
            case "compute" -> table.compute(key, (k, v) -> {
                inside.run();
                return "c";
            });
            case "computeIfPresent" -> table.computeIfPresent(key, (k, v) -> {
                inside.run();
                return "c";
            });
            default -> table.merge(key, "c", (a, b) -> {
                inside.run();
                return a + "+c";
            });
        };
    }

    static String call(java.util.function.Supplier<Object> step) {
        try {
            return String.valueOf(step.get());
        } catch (IllegalStateException | ConcurrentModificationException e) {
            return e.getClass().getSimpleName();
        }
    }

    static String mappings() {
        List<String> held = new ArrayList<>();
        for (Map.Entry<Object, Object> entry : table.entrySet()) {
            if (!entry.getKey().toString().startsWith("f")) {
                held.add(entry.toString());
            }
        }
        Collections.sort(held);
        return held.toString();
    }

    static String broken(Object... keys) {
        Set<String> names = new HashSet<>();
        int walked = 0;
        for (Object key : table.keySet()) {
            walked++;
            if (!names.add(key.toString())) {
                return "held twice: " + key;
            }
        }
        if (walked != table.size()) {
            return "size " + table.size() + " walked " + walked;
        }
        for (Object key : keys) {
            table.put(key, "again");
            if (!"again".equals(table.get(key))) {
                return "not written: " + key;
            }
            table.remove(key);
            if (table.get(key) != null || table.containsKey(key)) {
                return "not removed: " + key;
            }
        }
        return null;
    }

    static int cases;
    static int waited;
    static final List<String> failures = new ArrayList<>();

    static void run(boolean all, String write, String compute, String relation, boolean held, boolean grows,
            boolean running, String at) throws InterruptedException {
        String label = write + " / " + compute + " " + relation + (held ? " held" : " absent")
                + (grows ? " grows" : "") + (running ? " running" : " ended") + " in " + at;
        table = new Table();
        K x = new K("x", 1);
        K key = new K("k", 1);
        K other = switch (relation) {
            case "same key" -> new K("k", 1);
            case "same hash" -> new K("y", 1);
            default -> new K("y", 2);
        };
        table.put(x, "old");
        if (held) {
            table.put(new K("k", 1), "old");
        }
        // The table grows at the addition that finds 8 mappings.
        for (int i = table.size(); grows && i < 8; i++) {
            table.put("f" + i, "filler");
        }
        stage = 0;
        site = at;
        String[] results = new String[2];
        boolean[] ran = new boolean[1];
        boolean[] returned = new boolean[1];
        writer = new Thread(() -> {
            synchronized (table) {
                armed = true;
                results[0] = call(() -> write(write, key));
                if (!armed) {
                    waited++;
                }
                armed = false;
                returned[0] = true;
                reach(3);
                reach(1);
            }
        });
        Thread computer = new Thread(() -> {
            synchronized (table) {
                await(1);
                results[1] = call(() -> compute(compute, other, () -> {
                    ran[0] = !returned[0];
                    if (running) {
                        reach(2);
                        await(3);
                    }
                }));
                reach(2);
            }
        });
        writer.start();
        computer.start();
        writer.join();
        computer.join();
        cases++;
        if (!all) {
            System.out.println(label + ": " + results[0] + " " + results[1] + " " + mappings());
        }
        // A write that adds, of a key whose computation was still running when it returned.
        boolean adds = List.of("put", "putIfAbsent", "computeIfAbsent", "compute", "merge", "putAll").contains(write);
        if (all && adds && running && ran[0] && !held && relation.equals("same key")
                && !at.equals("rehash") && !results[0].equals("IllegalStateException")) {
            failures.add(label + ": not refused, " + results[0]);
        }
        String broken = broken(x, key, other);
        if (broken != null) {
            failures.add(label + ": " + broken);
        }
    }

    // Each search of the write lets another computation of its hash code begin.
    static void everySearch(String write) throws InterruptedException {
        List<Thread> started = new ArrayList<>();
        boolean[] done = new boolean[1];
        int[] begun = new int[1];
        table = new Properties();
        Object[] result = new Object[1];
        class Stored {
            @Override
            public int hashCode() {
                return 1;
            }
        }
        class Written {
            @Override
            public int hashCode() {
                return 1;
            }

            @Override
            public boolean equals(Object o) {
                if (o instanceof Stored) {
                    int mine = started.size();
                    Thread t = new Thread(() -> {
                        synchronized (table) {
                            table.computeIfAbsent(new K("c" + mine, 1), k -> {
                                begun[0]++;
                                table.notifyAll();
                                while (!done[0]) {
                                    try {
                                        table.wait();
                                    } catch (InterruptedException e) {
                                        throw new AssertionError(e);
                                    }
                                }
                                return null;
                            });
                        }
                    });
                    started.add(t);
                    t.start();
                    while (begun[0] <= mine) {
                        try {
                            table.wait();
                        } catch (InterruptedException e) {
                            throw new AssertionError(e);
                        }
                    }
                }
                return false;
            }
        }
        table.put(new Stored(), "old");
        site = "none";
        synchronized (table) {
            result[0] = call(() -> write(write, new Written()));
            done[0] = true;
            table.notifyAll();
        }
        for (Thread t : started) {
            t.join();
        }
        System.out.println("every search " + write + ": " + result[0] + " after " + started.size() + ", size " + table.size());
    }

    // A computation that ends while the write compares its key leaves the later ones compared.
    static boolean endFirst;
    static boolean firstEnded;

    static void waitFor(java.util.function.BooleanSupplier condition) {
        while (!condition.getAsBoolean()) {
            try {
                table.wait();
            } catch (InterruptedException e) {
                throw new AssertionError(e);
            }
        }
    }

    static void endsDuringCheck(String write) throws InterruptedException {
        table = new Properties();
        stage = 0;
        endFirst = false;
        firstEnded = false;
        boolean[] done = new boolean[1];
        K first = new K("y", 1);
        K second = new K("k", 1);
        Thread one = new Thread(() -> {
            synchronized (table) {
                table.computeIfAbsent(first, k -> {
                    reach(1);
                    waitFor(() -> endFirst);
                    return null;
                });
                firstEnded = true;
                table.notifyAll();
            }
        });
        Thread two = new Thread(() -> {
            synchronized (table) {
                await(1);
                table.computeIfAbsent(second, k -> {
                    reach(2);
                    waitFor(() -> done[0]);
                    return "c";
                });
            }
        });
        one.start();
        two.start();
        String[] result = new String[1];
        synchronized (table) {
            await(2);
            K key = new K("k", 1);
            stage = 0;
            writer = Thread.currentThread();
            site = "equals";
            armed = true;
            // Once the write waits in equals, the first computation ends before it goes on.
            Thread helper = new Thread(() -> {
                synchronized (table) {
                    waitFor(() -> !armed);
                    endFirst = true;
                    table.notifyAll();
                    waitFor(() -> firstEnded);
                    reach(2);
                }
            });
            helper.start();
            result[0] = call(() -> write(write, key));
            done[0] = true;
            table.notifyAll();
        }
        one.join();
        two.join();
        System.out.println("ends during the check, " + write + ": " + result[0] + " " + mappings()
                + ", ended first " + firstEnded);
    }

    /** A mapping of another key with the same hash, added after the growth, makes the write search again. */
    static void searchesAgain(String write) {
        Table grown = new Table();
        for (int i = 0; i < 8; i++) {
            grown.put("filler" + i, "f");
        }
        grown.afterGrowth = () -> {
            grown.afterGrowth = () -> { };
            grown.put(new K("other", 1234567), "o");
        };
        table = grown;
        compared = 0;
        write(write, new K("k", 1234567));
        System.out.println(write + " compared " + compared + ", size " + grown.size());
    }

    public static void main(String[] args) throws InterruptedException {
        boolean all = System.getenv("OVERLAP") != null;
        for (String write : WRITES) {
            for (String compute : COMPUTES) {
                for (String relation : new String[] {"same key", "same hash", "other hash"}) {
                    for (boolean held : new boolean[] {false, true}) {
                        for (boolean grows : new boolean[] {false, true}) {
                            for (boolean running : new boolean[] {false, true}) {
                                for (String at : new String[] {"hashCode", "equals", "rehash"}) {
                                    // The JVM waits forever where a waiting equals or function
                                    // holds a place the other thread needs, and calls no rehash().
                                    boolean jvm = at.equals("hashCode") && (!running || relation.equals("other hash"));
                                    if (all || jvm) {
                                        run(all, write, compute, relation, held, grows, running, at);
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
        System.out.println(cases + " cases, " + (all ? waited + " waited, " : "") + failures.size() + " failures");
        failures.stream().limit(20).forEach(System.out::println);
        if (all) {
            for (String write : new String[] {"put", "putIfAbsent", "computeIfAbsent", "compute", "merge", "putAll"}) {
                everySearch(write);
                endsDuringCheck(write);
                searchesAgain(write);
            }
        }
    }
}
