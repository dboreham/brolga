import java.util.*;

/**
 * Random operations on hash maps whose keys have few hash codes, each compared with a list of pairs.
 * The compareTo of the program's keys answers at random and throws at times, and no result may
 * depend on it, so the JVM's map is not the reference here: the list is.
 */
public class MapSameHashModel {
    static Random random;
    // An Alias and its string are told apart by the order of their chain, which the list has for a
    // HashMap alone.
    static boolean aliases;

    // "Aa" and "BB" have the same hash code, so all strings of one length built from them do too.
    static String text(int i, int blocks) {
        StringBuilder s = new StringBuilder();
        for (int b = blocks - 1; b >= 0; b--) {
            s.append((i >> b & 1) == 0 ? "Aa" : "BB");
        }
        return s.toString();
    }

    static final int[] HASHES = {
        text(0, 8).hashCode(), text(0, 9).hashCode(), 0, 1 << 16 | 1, 2 << 16 | 2, 64, 128
    };

    static final class Liar implements Comparable<Object> {
        final int id;
        final int hash;

        Liar(int id, int hash) {
            this.id = id;
            this.hash = hash;
        }

        @Override
        public int hashCode() {
            return hash;
        }

        @Override
        public boolean equals(Object other) {
            return other instanceof Liar liar && liar.id == id && liar.hash == hash;
        }

        @Override
        public int compareTo(Object other) {
            if (random.nextInt(8) == 0) {
                throw new IllegalStateException("compareTo");
            }
            return random.nextInt(3) - 1;
        }

        @Override
        public String toString() {
            return "liar " + id + "/" + hash;
        }
    }

    record Plain(int id, int hash) {
        @Override
        public int hashCode() {
            return hash;
        }
    }

    /** Equals a string of its text, though no string equals it. */
    record Alias(String text) {
        @Override
        public int hashCode() {
            return text.hashCode();
        }

        @Override
        public boolean equals(Object other) {
            return text.equals(other) || other instanceof Alias alias && alias.text.equals(text);
        }
    }

    static Object key(int kinds) {
        int kind = random.nextInt(kinds);
        int id = random.nextInt(250);
        int hash = HASHES[random.nextInt(HASHES.length)];
        return switch (kind) {
            case 0 -> text(id, random.nextInt(8) == 0 ? 9 : 8);
            case 1 -> Long.valueOf((long) id << 32 | ((id ^ hash) & 0xffffffffL));
            case 2 -> Double.longBitsToDouble((long) id << 32 | ((id ^ hash) & 0xffffffffL));
            case 3 -> new UUID((long) id << 32 | ((id ^ hash) & 0xffffffffL), 0);
            case 4 -> Integer.valueOf(id << 16 | id);
            case 5 -> new Plain(id, hash);
            case 6 -> new Liar(id, hash);
            case 7 -> id < 3 ? null : aliases ? new Alias(text(id, 8)) : text(id, 8);
            default -> new Plain(id, HASHES[0]);
        };
    }

    static final class Pair {
        final Object key;
        Integer value;

        Pair(Object key, Integer value) {
            this.key = key;
            this.value = value;
        }
    }

    /** The pairs in the order a chain holds them, or for a LinkedHashMap in its order. */
    static final class Model {
        final List<Pair> pairs = new ArrayList<>();
        final boolean linked;
        final boolean accessOrder;

        Model(boolean linked, boolean accessOrder) {
            this.linked = linked;
            this.accessOrder = accessOrder;
        }

        int find(Object key) {
            for (int i = 0; i < pairs.size(); i++) {
                Object held = pairs.get(i).key;
                if (Objects.hashCode(key) == Objects.hashCode(held) && (key == null ? held == null : key.equals(held))) {
                    return i;
                }
            }
            return -1;
        }

        void used(int i) {
            if (accessOrder) {
                pairs.add(pairs.remove(i));
            }
        }

        // A compute-style call links at the head of the chain, which changes no linked order.
        void insert(Object key, Integer value, boolean atHead) {
            if (atHead && !linked) {
                pairs.add(0, new Pair(key, value));
            } else {
                pairs.add(new Pair(key, value));
            }
        }
    }

    static void expect(Object actual, Object expected, String what) {
        if (!Objects.equals(actual, expected)) {
            throw new AssertionError(what + ": " + actual + ", want " + expected);
        }
    }

    static void step(HashMap<Object, Integer> map, Model model, Object key, int operation) {
        int at = model.find(key);
        Integer old = at < 0 ? null : model.pairs.get(at).value;
        Integer next = random.nextInt(1000);
        switch (operation) {
            case 0, 1, 2 -> {
                expect(map.put(key, next), old, "put");
                if (at < 0) {
                    model.insert(key, next, false);
                } else {
                    model.pairs.get(at).value = next;
                    model.used(at);
                }
            }
            case 3 -> {
                expect(map.putIfAbsent(key, next), old, "putIfAbsent");
                if (at < 0) {
                    model.insert(key, next, false);
                } else {
                    model.used(at);
                }
            }
            case 4 -> {
                expect(map.get(key), old, "get");
                if (at >= 0) {
                    model.used(at);
                }
            }
            case 5 -> expect(map.containsKey(key), at >= 0, "containsKey");
            case 6, 7 -> {
                expect(map.remove(key), old, "remove");
                if (at >= 0) {
                    model.pairs.remove(at);
                }
            }
            case 8 -> {
                Integer wanted = random.nextBoolean() ? old : next;
                boolean held = at >= 0 && Objects.equals(old, wanted);
                expect(map.remove(key, wanted), held, "remove pair");
                if (held) {
                    model.pairs.remove(at);
                }
            }
            case 9 -> {
                Integer result = next % 3 == 0 ? null : next;
                expect(map.compute(key, (k, v) -> result), result, "compute");
                if (at >= 0 && result == null) {
                    model.pairs.remove(at);
                } else if (at >= 0) {
                    model.pairs.get(at).value = result;
                    model.used(at);
                } else if (result != null) {
                    model.insert(key, result, true);
                }
            }
            case 10 -> {
                expect(map.computeIfAbsent(key, k -> next), at < 0 ? next : old, "computeIfAbsent");
                if (at < 0) {
                    model.insert(key, next, true);
                } else {
                    model.used(at);
                }
            }
            case 11 -> {
                Integer sum = at < 0 ? next : next % 4 == 0 ? null : (Integer) (old + next);
                expect(map.merge(key, next, (a, b) -> next % 4 == 0 ? null : a + b), sum, "merge");
                if (at < 0) {
                    model.insert(key, sum, true);
                } else if (sum == null) {
                    model.pairs.remove(at);
                } else {
                    model.pairs.get(at).value = sum;
                    model.used(at);
                }
            }
            case 12 -> {
                expect(map.replace(key, next), old, "replace");
                if (at >= 0) {
                    model.pairs.get(at).value = next;
                    model.used(at);
                }
            }
            case 13 -> {
                if (map.isEmpty()) {
                    return;
                }
                int skip = random.nextInt(map.size());
                Iterator<Object> keys = map.keySet().iterator();
                Object taken = keys.next();
                for (int i = 0; i < skip; i++) {
                    taken = keys.next();
                }
                keys.remove();
                int gone = model.find(taken);
                // An Alias in front of its string is found for the string.
                for (int i = 0; i < model.pairs.size(); i++) {
                    if (model.pairs.get(i).key == taken) {
                        gone = i;
                    }
                }
                model.pairs.remove(gone);
            }
            case 14 -> {
                expect(map.keySet().remove(key), at >= 0, "keySet remove");
                if (at >= 0) {
                    model.pairs.remove(at);
                }
            }
            default -> {
                if (map instanceof LinkedHashMap<Object, Integer> linked) {
                    boolean first = random.nextBoolean();
                    expect(first ? linked.putFirst(key, next) : linked.putLast(key, next), old, "putFirst");
                    Pair pair = at < 0 ? new Pair(key, next) : model.pairs.remove(at);
                    pair.value = next;
                    model.pairs.add(first ? 0 : model.pairs.size(), pair);
                }
            }
        }
    }

    // A LinkedHashMap iterates as the list does. A HashMap keeps the list's order among keys of one
    // hash code, which share a bucket however large the table is.
    static void compare(HashMap<Object, Integer> map, Model model) {
        expect(map.size(), model.pairs.size(), "size");
        List<Map.Entry<Object, Integer>> walked = new ArrayList<>(map.entrySet());
        expect(walked.size(), model.pairs.size(), "walked");
        if (!model.linked) {
            walked.sort(Comparator.comparingInt(e -> Objects.hashCode(e.getKey())));
        }
        List<Pair> pairs = new ArrayList<>(model.pairs);
        if (!model.linked) {
            pairs.sort(Comparator.comparingInt(p -> Objects.hashCode(p.key)));
        }
        for (int i = 0; i < pairs.size(); i++) {
            if (walked.get(i).getKey() != pairs.get(i).key) {
                throw new AssertionError("order at " + i + ": " + walked.get(i).getKey() + ", want " + pairs.get(i).key);
            }
            expect(walked.get(i).getValue(), pairs.get(i).value, "value");
        }
        for (Pair pair : model.pairs) {
            expect(map.containsKey(pair.key), true, "held " + pair.key);
        }
    }

    // The entries of one hash code that there are most of. They share a bucket.
    static int largestGroup(Model model) {
        Map<Integer, Integer> groups = new TreeMap<>();
        groups.put(0, 0);
        for (Pair pair : model.pairs) {
            groups.merge(Objects.hashCode(pair.key), 1, Integer::sum);
        }
        return Collections.max(groups.values());
    }

    public static void main(String[] args) {
        int operations = 0;
        int longest = 0;
        for (int round = 0; round < 240; round++) {
            random = new Random(round);
            int shape = round % 3;
            aliases = shape == 0;
            HashMap<Object, Integer> map = switch (shape) {
                case 0 -> new HashMap<>();
                case 1 -> new LinkedHashMap<>();
                default -> new LinkedHashMap<>(16, 0.75f, true);
            };
            Model model = new Model(shape > 0, shape == 2);
            // Strings alone, then strings and numbers, then every kind.
            int kinds = switch (round / 3 % 4) {
                case 0 -> 1;
                case 1 -> 5;
                default -> 9;
            };
            try {
                for (int i = 0; i < 600; i++) {
                    // Now more is added, now more is removed, so buckets get and lose their index.
                    int operation = random.nextInt(16);
                    if (random.nextInt(2) == 0) {
                        operation = i / 150 % 2 == 0 ? 0 : 6;
                    }
                    Object key = key(kinds);
                    if (operation == 6 && !model.pairs.isEmpty()) {
                        key = model.pairs.get(random.nextInt(model.pairs.size())).key;
                    }
                    step(map, model, key, operation);
                    operations++;
                    if (i % 50 == 49) {
                        longest = Math.max(longest, largestGroup(model));
                    }
                    if (random.nextInt(60) == 0) {
                        compare(map, model);
                    }
                    // A copy of a map that holds an Alias beside its string keeps one of the two.
                    if (random.nextInt(250) == 0 && map.keySet().stream().noneMatch(k -> k instanceof Alias)) {
                        @SuppressWarnings("unchecked")
                        HashMap<Object, Integer> copy = (HashMap<Object, Integer>) map.clone();
                        map = copy;
                        compare(map, model);
                    }
                    if (random.nextInt(900) == 0) {
                        map.clear();
                        model.pairs.clear();
                    }
                }
                compare(map, model);
            } catch (AssertionError e) {
                System.out.println("round " + round + ": " + e.getMessage());
                return;
            }
        }
        System.out.println(operations + " operations match, one hash code held over 80 keys: " + (longest > 80));
    }
}
