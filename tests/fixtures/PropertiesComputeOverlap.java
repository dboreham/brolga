import java.util.*;
import java.util.function.BiFunction;

/**
 * computeIfAbsent, computeIfPresent, compute and merge of a Properties on two threads, each pair
 * overlapping through wait and notify, ending in both orders, with a value, a null or a throw from
 * either function. Keys in different places of the JVM's table are printed and compared with the
 * JVM. With OVERLAP set the keys share a hash code, or are one key, and the JVM waits forever: each
 * thread holds the place of its key while it waits. So those cases are compared with fixed answers:
 * two keys of one hash code must do what two keys apart do, and also refuse a write of the other
 * key while its value is still being computed; one key is checked against expected().
 */
public class PropertiesComputeOverlap {
    static final String[] KINDS = {"computeIfAbsent", "computeIfPresent", "compute absent", "compute present", "merge"};
    static final String[] OUTCOMES = {"value", "null", "throw"};

    static final class Key {
        final String name;
        final int hash;

        Key(String name, int hash) {
            this.name = name;
            this.hash = hash;
        }

        @Override
        public int hashCode() {
            return hash;
        }

        @Override
        public boolean equals(Object other) {
            return other instanceof Key key && key.name.equals(name);
        }

        @Override
        public String toString() {
            return name;
        }
    }

    static boolean present(String kind) {
        return !kind.equals("computeIfAbsent") && !kind.equals("compute absent");
    }

    static final class Case {
        final Properties table = new Properties();
        final Object[] keys;
        final String[] kinds;
        final String[] outcomes;
        final boolean firstEndsFirst;
        final boolean probeOther;
        final StringBuilder[] logs = {new StringBuilder(), new StringBuilder()};
        final boolean[] running = new boolean[2];
        int stage;

        Case(Object[] keys, String[] kinds, String[] outcomes, boolean firstEndsFirst, boolean probeOther) {
            this.keys = keys;
            this.kinds = kinds;
            this.outcomes = outcomes;
            this.firstEndsFirst = firstEndsFirst;
            this.probeOther = probeOther;
        }

        void await(int wanted) {
            while (stage < wanted) {
                try {
                    table.wait();
                } catch (InterruptedException e) {
                    throw new AssertionError(e);
                }
            }
        }

        void signal(int reached) {
            stage = Math.max(stage, reached);
            table.notifyAll();
        }

        // Refused while the key's value is computed; otherwise the value differs and nothing happens.
        String probe(Object key) {
            try {
                table.remove(key, "never");
                return "open";
            } catch (IllegalStateException e) {
                return "guarded";
            }
        }

        Object apply(int side) {
            running[side] = true;
            if (side == 0) {
                signal(1);
                await(2);
                if (!firstEndsFirst) {
                    await(4);
                }
            } else {
                signal(2);
                if (firstEndsFirst) {
                    await(3);
                }
            }
            logs[side].append(" own ").append(probe(keys[side]));
            if (probeOther) {
                logs[side].append(" other ").append(probe(keys[1 - side]));
            }
            running[side] = false;
            return switch (outcomes[side]) {
                case "value" -> "v" + side;
                case "null" -> null;
                default -> throw new IllegalArgumentException();
            };
        }

        void call(int side) {
            Object key = keys[side];
            BiFunction<Object, Object, Object> function = (a, b) -> apply(side);
            try {
                Object result = switch (kinds[side]) {
                    case "computeIfAbsent" -> table.computeIfAbsent(key, k -> apply(side));
                    case "computeIfPresent" -> table.computeIfPresent(key, function);
                    case "merge" -> table.merge(key, "m", function);
                    default -> table.compute(key, function);
                };
                logs[side].append(" = ").append(result);
            } catch (IllegalStateException | IllegalArgumentException e) {
                logs[side].append(" = ").append(e.getClass().getSimpleName());
            }
        }

        String run() {
            for (int side = 0; side < 2; side++) {
                if (present(kinds[side])) {
                    // One key is there from the start only if the first call needs it.
                    if (side == 0 || !keys[1].equals(keys[0])) {
                        table.put(keys[side], "a" + side);
                    }
                }
            }
            Thread second = new Thread(() -> {
                synchronized (table) {
                    await(1);
                    call(1);
                    signal(2);
                    signal(4);
                }
            });
            second.start();
            synchronized (table) {
                call(0);
                signal(1);
                signal(3);
            }
            try {
                second.join();
            } catch (InterruptedException e) {
                throw new AssertionError(e);
            }
            return "first" + logs[0] + "; second" + logs[1] + "; " + mappings();
        }

        // The mappings in key order, after checking that each key is held once, found and counted,
        // that a key that is not held finds nothing, and that every key can be written again.
        String mappings() {
            Map<String, Object> held = new TreeMap<>();
            int walked = 0;
            for (Object key : Collections.list(table.keys())) {
                walked++;
                Object value = table.get(key);
                if (value == null || held.put(key.toString(), value) != null) {
                    throw new AssertionError("lost or twice: " + key);
                }
            }
            if (walked != table.size()) {
                throw new AssertionError("size " + table.size() + ", walked " + walked);
            }
            for (Object key : keys) {
                if (!held.containsKey(key.toString()) && (table.get(key) != null || table.containsKey(key))) {
                    throw new AssertionError("removed and found: " + key);
                }
            }
            for (Object key : keys) {
                table.put(key, "after");
                table.remove(key);
                if (table.get(key) != null) {
                    throw new AssertionError("there twice: " + key);
                }
            }
            if (table.size() != 0) {
                throw new AssertionError("left over: " + table);
            }
            return held.toString();
        }
    }

    interface Body {
        void run(String label, String[] kinds, String[] outcomes, boolean firstEndsFirst);
    }

    static void each(Body body) {
        for (String first : KINDS) {
            for (String second : KINDS) {
                for (boolean firstEndsFirst : new boolean[] {true, false}) {
                    for (String a : OUTCOMES) {
                        for (String b : OUTCOMES) {
                            body.run(first + " " + a + ", " + second + " " + b + ", "
                                    + (firstEndsFirst ? "first" : "second") + " ends first",
                                    new String[] {first, second}, new String[] {a, b}, firstEndsFirst);
                        }
                    }
                }
            }
        }
    }

    // Strings, and keys of the program's own, whose chains a Properties walks in another way.
    static Object[] keys(boolean strings, boolean oneHash) {
        String one = oneHash ? "Aa" : "a";
        String two = oneHash ? "BB" : "b";
        return strings ? new Object[] {one, two}
                : new Object[] {new Key(one, one.hashCode()), new Key(two, two.hashCode())};
    }

    static void apart() {
        for (boolean strings : new boolean[] {true, false}) {
            each((label, kinds, outcomes, firstEndsFirst) -> System.out.println(label + ": "
                    + new Case(keys(strings, false), kinds, outcomes, firstEndsFirst, false).run()));
        }
    }

    // Whether the other thread's value is being computed when this side's function probes: the
    // side that ends first probes while the other still waits.
    static String expectedProbes(String line, String[] kinds, boolean firstEndsFirst) {
        for (int side = 0; side < 2; side++) {
            boolean endsFirst = (side == 0) == firstEndsFirst;
            boolean guarded = endsFirst && !present(kinds[1 - side]);
            int at = line.indexOf(side == 0 ? "first" : "second");
            int own = line.indexOf(" own ", at);
            int end = line.indexOf(" = ", at);
            if (own >= 0 && own < end) {
                String probe = line.substring(own, end);
                line = line.substring(0, own) + probe + " other " + (guarded ? "guarded" : "open")
                        + line.substring(end);
            }
        }
        return line;
    }

    static void oneHash() {
        int[] cases = new int[1];
        for (boolean strings : new boolean[] {true, false}) {
            each((label, kinds, outcomes, firstEndsFirst) -> {
                cases[0]++;
                String far = new Case(keys(strings, false), kinds, outcomes, firstEndsFirst, false).run()
                        .replace("a=", "Aa=").replace("b=", "BB=");
                String near = new Case(keys(strings, true), kinds, outcomes, firstEndsFirst, true).run();
                String expected = expectedProbes(far, kinds, firstEndsFirst);
                if (!near.equals(expected)) {
                    System.out.println(label + ": " + near + " / expected " + expected);
                }
            });
        }
        System.out.println(cases[0] + " cases of one hash code");
    }

    // One key in both calls. A computation of an absent key refuses the second call. Otherwise both
    // functions run, and the results are applied in the order the calls end: a value only to a
    // mapping that is still held, a null removes it, a throw changes nothing.
    static String expected(String[] kinds, String[] outcomes, boolean firstEndsFirst) {
        boolean refused = !present(kinds[0]);
        // computeIfAbsent finds the key and calls nothing.
        boolean calls = !refused && !kinds[1].equals("computeIfAbsent");
        String value = present(kinds[0]) ? "a0" : null;
        String[] results = new String[2];
        String[] probes = {"", ""};
        results[1] = refused ? "IllegalStateException" : value;
        int[] order = firstEndsFirst ? new int[] {0, 1} : new int[] {1, 0};
        for (int side : order) {
            if (side == 1 && !calls) {
                continue;
            }
            probes[side] = refused ? " own guarded other guarded" : " own open other open";
            switch (outcomes[side]) {
                case "value" -> {
                    results[side] = "v" + side;
                    if (refused || value != null) {
                        value = "v" + side;
                    }
                }
                case "null" -> {
                    results[side] = "null";
                    value = null;
                }
                default -> results[side] = "IllegalArgumentException";
            }
        }
        return "first" + probes[0] + " = " + results[0] + "; second" + probes[1] + " = " + results[1] + "; "
                + (value == null ? "{}" : "{Aa=" + value + "}");
    }

    static void oneKey() {
        int[] cases = new int[1];
        for (boolean strings : new boolean[] {true, false}) {
            each((label, kinds, outcomes, firstEndsFirst) -> {
                cases[0]++;
                Object key = keys(strings, true)[0];
                Object equal = strings ? new String("Aa") : new Key("Aa", "Aa".hashCode());
                String got = new Case(new Object[] {key, equal}, kinds, outcomes, firstEndsFirst, true).run();
                String expected = expected(kinds, outcomes, firstEndsFirst);
                if (!got.equals(expected)) {
                    System.out.println(label + ": " + got + " / expected " + expected);
                }
            });
        }
        System.out.println(cases[0] + " cases of one key");
    }

    public static void main(String[] args) {
        if (System.getenv("OVERLAP") == null) {
            apart();
        } else {
            oneHash();
            oneKey();
        }
    }
}
