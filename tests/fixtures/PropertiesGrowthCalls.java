import java.util.*;

/**
 * How often each writing operation calls hashCode and equals, with and without a growth of the
 * table, for a new key, a present key and a refused one. A Hashtable asks a new key for its hash
 * code again when it grows; a Properties does not. A Properties calls rehash() here and not on the
 * JVM, so only a Hashtable's calls of it are printed. load() makes only String keys, so it is
 * walked for what the table then holds.
 */
public class PropertiesGrowthCalls {
    static int hashes;
    static int equalses;
    static int rehashes;

    static final class K {
        final String name;
        final int hash;

        K(String name, int hash) {
            this.name = name;
            this.hash = hash;
        }

        @Override
        public int hashCode() {
            hashes++;
            return hash;
        }

        @Override
        public boolean equals(Object other) {
            equalses++;
            return other instanceof K k && k.name.equals(name);
        }

        @Override
        public String toString() {
            return name;
        }
    }

    static final class Table extends Hashtable<Object, Object> {
        Table() {
        }

        Table(Map<Object, Object> map) {
            super(map);
        }

        @Override
        protected void rehash() {
            rehashes++;
            super.rehash();
        }
    }

    static void count(String label, boolean properties, Runnable step) {
        hashes = 0;
        equalses = 0;
        rehashes = 0;
        String outcome = "ok";
        try {
            step.run();
        } catch (RuntimeException e) {
            outcome = e.getClass().getSimpleName();
        }
        System.out.println(label + " hash=" + hashes + " equals=" + equalses
                + (properties ? "" : " rehash=" + rehashes) + " " + outcome);
    }

    static final String[] WRITES = {"put", "putIfAbsent", "computeIfAbsent", "compute", "merge", "putAll"};

    static void write(Hashtable<Object, Object> table, String write, Object key, Object value, Map<Object, Object> source) {
        switch (write) {
            case "put" -> table.put(key, value);
            case "putIfAbsent" -> table.putIfAbsent(key, value);
            case "computeIfAbsent" -> table.computeIfAbsent(key, k -> value);
            case "compute" -> table.compute(key, (k, v) -> value);
            case "merge" -> table.merge(key, value, (a, b) -> b);
            default -> table.putAll(source);
        }
    }

    public static void main(String[] args) throws Exception {
        for (boolean properties : new boolean[] {false, true}) {
            for (int held : new int[] {3, 8}) {
                for (String kind : new String[] {"new", "present", "refused"}) {
                    for (String write : WRITES) {
                        Hashtable<Object, Object> table = properties ? new Properties() : new Table();
                        for (int i = 0; i < held; i++) {
                            table.put(new K("f" + i, i), "v");
                        }
                        K key = kind.equals("present") ? new K("f1", 1) : new K("k", 1);
                        // A refused write is one without a value: it throws or adds nothing.
                        String value = kind.equals("refused") ? null : "x";
                        Map<Object, Object> source = new LinkedHashMap<>();
                        if (write.equals("putAll")) {
                            source = new AbstractMap<>() {
                                @Override
                                public Set<Map.Entry<Object, Object>> entrySet() {
                                    return Set.of(new AbstractMap.SimpleEntry<>(key, value));
                                }
                            };
                        }
                        Map<Object, Object> from = source;
                        String label = (properties ? "Properties " : "Hashtable ") + held + " " + kind + " " + write;
                        count(label, properties, () -> write(table, write, key, value, from));
                        System.out.println("  size " + table.size() + " holds " + table.containsKey(key));
                    }
                }
            }
        }
        for (int held : new int[] {3, 8, 20}) {
            Map<Object, Object> source = new LinkedHashMap<>();
            for (int i = 0; i < held; i++) {
                source.put(new K("f" + i, i), "v");
            }
            count("copy " + held, false, () -> new Table(source));
            Properties into = new Properties();
            count("putAll into Properties " + held, true, () -> into.putAll(source));
        }
        for (int lines : new int[] {3, 8, 30}) {
            StringBuilder text = new StringBuilder();
            for (int i = 0; i < lines; i++) {
                text.append("key").append(i).append('=').append(i).append('\n');
            }
            Properties loaded = new Properties();
            loaded.load(new java.io.StringReader(text.toString()));
            loaded.load(new java.io.StringReader(text.toString()));
            System.out.println("load " + lines + " size " + loaded.size() + " " + loaded.getProperty("key2"));
        }
    }
}
