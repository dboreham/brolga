import java.util.*;
import java.util.function.*;

/**
 * Every method of the views of an IdentityHashMap, of their entries and of a set made from one, with
 * keys and values that are all equal() to each other and differ by identity.
 */
public class IdentityViews {
    static int asked;

    static final class Key {
        final String name;
        Key(String name) { this.name = name; }
        @Override public int hashCode() { return 7; }
        @Override public boolean equals(Object o) { asked++; return o instanceof Key; }
        @Override public String toString() { return name; }
    }

    static final Key A = new Key("a"), B = new Key("b"), C = new Key("c"), D = new Key("d");
    static final Key V = new Key("v"), W = new Key("w"), X = new Key("x");

    static IdentityHashMap<Key, Key> map(Key... pairs) {
        IdentityHashMap<Key, Key> m = new IdentityHashMap<>();
        for (int i = 0; i < pairs.length; i += 2) m.put(pairs[i], pairs[i + 1]);
        return m;
    }

    static int id(Object o) { return System.identityHashCode(o); }

    /** The contents by name, sorted, since an identity map's order differs between runs. */
    static String show(Object o) {
        if (o instanceof Map<?, ?> m) o = m.entrySet();
        if (o instanceof Object[] array) o = Arrays.asList(array);
        List<String> out = new ArrayList<>();
        for (Object e : (Iterable<?>) o) out.add(String.valueOf(e));
        Collections.sort(out);
        return out.toString();
    }

    static String run(Supplier<Object> call) {
        try {
            return String.valueOf(call.get());
        } catch (RuntimeException e) {
            return e.getClass().getSimpleName();
        }
    }

    static Set<Key> identity(Key... keys) {
        Set<Key> s = Collections.newSetFromMap(new IdentityHashMap<>());
        s.addAll(Arrays.asList(keys));
        return s;
    }

    static final Map<String, Supplier<Collection<Key>>> KEY_ARGS = new LinkedHashMap<>();

    static {
        Key[][] contents = {{}, {A}, {C}, {A, B}, {A, C}, {C, D}, {A, B, C}, {C, D, X, W}};
        for (Key[] keys : contents) {
            String n = Arrays.toString(keys);
            KEY_ARGS.put("list" + n, () -> new ArrayList<>(Arrays.asList(keys)));
            KEY_ARGS.put("identity" + n, () -> identity(keys));
            KEY_ARGS.put("keys" + n, () -> {
                IdentityHashMap<Key, Key> m = new IdentityHashMap<>();
                for (Key k : keys) m.put(k, V);
                return m.keySet();
            });
        }
        KEY_ARGS.put("hashSet[a]", () -> new HashSet<>(List.of(A)));
        KEY_ARGS.put("hashSet[c]", () -> new HashSet<>(List.of(C)));
    }

    /** A set of keys with a and b in it, however it was made. */
    static void keys(String name, Supplier<Object[]> make) {
        @SuppressWarnings("unchecked")
        Function<Object[], Set<Key>> set = made -> (Set<Key>) made[0];
        Set<Key> s = set.apply(make.get());
        System.out.println(name + " hash " + (s.hashCode() == id(A) + id(B)) + " contains " + s.contains(A)
                + s.contains(C) + s.contains(null) + " size " + s.size() + " " + show(s) + " " + show(s.toArray())
                + " " + show(s.toArray(new Key[0])) + " " + show(s.toArray(Key[]::new)) + " "
                + show(s.stream().toList()) + " add " + run(() -> s.add(C)));
        KEY_ARGS.forEach((argName, arg) -> {
            StringBuilder out = new StringBuilder(name + " " + argName + ":");
            asked = 0;
            Set<Key> fresh = set.apply(make.get());
            out.append(" containsAll ").append(fresh.containsAll(arg.get()));
            out.append(" equals ").append(fresh.equals(arg.get())).append(' ').append(arg.get().equals(fresh));
            for (String method : new String[] {"removeAll", "retainAll"}) {
                Object[] made = make.get();
                Set<Key> changed = set.apply(made);
                boolean result = method.equals("removeAll") ? changed.removeAll(arg.get())
                        : changed.retainAll(arg.get());
                out.append(' ').append(method).append(' ').append(result).append(show(changed)).append(show(made[1]));
            }
            System.out.println(out);
        });
        for (Key k : new Key[] {A, C, null}) {
            Object[] made = make.get();
            Set<Key> changed = set.apply(made);
            System.out.println(name + " remove " + k + " " + changed.remove(k) + show(made[1]));
        }
        Set<Key> two = set.apply(make.get());
        System.out.println(name + " null " + run(() -> two.removeAll(null)) + " " + run(() -> two.retainAll(null))
                + " " + run(() -> two.containsAll(null)) + " " + two.equals(null) + two.equals(two));
        Object[] made = make.get();
        Set<Key> changed = set.apply(made);
        System.out.println(name + " removeIf " + changed.removeIf(k -> k == A) + show(made[1]));
        for (Iterator<Key> i = changed.iterator(); i.hasNext();) {
            i.next();
            i.remove();
        }
        System.out.println(name + " iterator.remove " + show(made[1]));
        made = make.get();
        set.apply(made).clear();
        System.out.println(name + " clear " + show(made[1]) + set.apply(made).isEmpty() + set.apply(made).hashCode());
    }

    static Map.Entry<Key, Key> entry(Key k, Key v) {
        return new AbstractMap.SimpleEntry<>(k, v);
    }

    static Map.Entry<Key, Key> own(Key k, Key v) {
        return map(k, v).entrySet().iterator().next();
    }

    static void entries() {
        IdentityHashMap<Key, Key> m = map(A, V, B, W);
        Set<Map.Entry<Key, Key>> s = m.entrySet();
        System.out.println("entrySet hash " + (s.hashCode() == (id(A) ^ id(V)) + (id(B) ^ id(W))) + " map hash "
                + (m.hashCode() == s.hashCode()) + " " + show(s) + " " + show(s.toArray()) + " add "
                + run(() -> s.add(entry(C, X))));
        Key[][] pairs = {{A, V}, {A, W}, {A, X}, {C, V}, {B, W}, {null, null}};
        for (Key[] p : pairs) {
            for (boolean identity : new boolean[] {false, true}) {
                Map.Entry<Key, Key> e = identity ? own(p[0], p[1]) : entry(p[0], p[1]);
                IdentityHashMap<Key, Key> changed = map(A, V, B, W);
                System.out.println("entry " + e + " " + identity + " contains " + changed.entrySet().contains(e)
                        + " remove " + changed.entrySet().remove(e) + show(changed));
            }
        }
        System.out.println("entrySet contains other " + s.contains(null) + s.contains("a") + s.remove("a"));
        Map.Entry<Key, Key> e = own(A, V);
        System.out.println("entry equals " + e.equals(entry(A, V)) + e.equals(own(A, V)) + e.equals(entry(B, V))
                + e.equals(entry(A, W)) + e.equals(null) + e.equals("a") + " hash " + (e.hashCode() == (id(A) ^ id(V)))
                + " " + (own(null, V).hashCode() == id(V)) + (own(A, null).hashCode() == id(A))
                + (own(null, null).hashCode() == 0) + " " + e + e.getKey() + e.getValue() + e.setValue(X) + e);

        List<Map.Entry<Key, Key>> none = List.of();
        Object[][] args = {
            {"empty", none}, {"own[av]", List.of(own(A, V))}, {"plain[av]", List.of(entry(A, V))},
            {"own[aw]", List.of(own(A, W))}, {"own[av,bw]", List.of(own(A, V), own(B, W))},
            {"own[av,bw,cx]", List.of(own(A, V), own(B, W), own(C, X))},
            {"identity", map(A, V, B, W).entrySet()}, {"identity[av]", map(A, V).entrySet()},
            {"identity[cv,cw,cx]", map(C, V, D, W, X, X).entrySet()},
            {"set own", new HashSet<>(List.of(own(A, V), own(B, W)))},
            {"set plain", new HashSet<>(List.of(entry(A, V), entry(B, W)))},
            {"hashMap", new HashMap<>(Map.of(A, V)).entrySet()},
        };
        for (Object[] arg : args) {
            Collection<?> c = (Collection<?>) arg[1];
            StringBuilder out = new StringBuilder("entrySet " + arg[0] + ":");
            out.append(" containsAll ").append(s.containsAll(c));
            out.append(" equals ").append(map(A, V, B, W).entrySet().equals(c))
                    .append(' ').append(c.equals(map(A, V, B, W).entrySet()));
            IdentityHashMap<Key, Key> r = map(A, V, B, W);
            out.append(" removeAll ").append(run(() -> r.entrySet().removeAll(c))).append(show(r));
            IdentityHashMap<Key, Key> t = map(A, V, B, W);
            out.append(" retainAll ").append(run(() -> t.entrySet().retainAll(c))).append(show(t));
            System.out.println(out);
        }
        IdentityHashMap<Key, Key> f = map(A, V, B, W);
        System.out.println("entrySet removeIf " + f.entrySet().removeIf(x -> x.getKey() == A) + show(f));
        for (Iterator<Map.Entry<Key, Key>> i = f.entrySet().iterator(); i.hasNext();) {
            i.next();
            i.remove();
        }
        System.out.println("entrySet iterator.remove " + show(f));
    }

    static void values() {
        Collection<Key> s = map(A, V, B, W).values();
        System.out.println("values contains " + s.contains(V) + s.contains(X) + s.contains(null) + " equals "
                + s.equals(s) + s.equals(map(A, V, B, W).values()) + " " + show(s) + " " + show(s.toArray()) + " "
                + show(s.toArray(new Key[0])) + " add " + run(() -> s.add(X)));
        Key[][] contents = {{}, {V}, {X}, {V, W}, {V, X}, {X, C}, {V, W, X}};
        for (Key[] keys : contents) {
            for (int kind = 0; kind < 2; kind++) {
                Supplier<Collection<Key>> arg = kind == 0 ? () -> new ArrayList<>(Arrays.asList(keys))
                        : () -> identity(keys);
                IdentityHashMap<Key, Key> r = map(A, V, B, W);
                IdentityHashMap<Key, Key> t = map(A, V, B, W);
                System.out.println("values " + Arrays.toString(keys) + kind + " containsAll "
                        + s.containsAll(arg.get()) + " removeAll " + r.values().removeAll(arg.get()) + show(r)
                        + " retainAll " + t.values().retainAll(arg.get()) + show(t));
            }
        }
        for (Key k : new Key[] {V, X, null}) {
            IdentityHashMap<Key, Key> r = map(A, V, B, W, C, V);
            boolean removed = r.values().remove(k);
            System.out.println("values remove " + k + " " + removed + " " + r.size() + r.containsKey(B));
        }
        IdentityHashMap<Key, Key> f = map(A, V, B, W);
        System.out.println("values removeIf " + f.values().removeIf(x -> x == V) + show(f));
    }

    public static void main(String[] args) {
        Set<Key> nothing = identity();
        System.out.println("empty null " + run(() -> nothing.removeAll(null)) + " "
                + run(() -> map().keySet().removeAll(null)) + " " + run(() -> map().entrySet().removeAll(null)));
        keys("keySet", () -> {
            IdentityHashMap<Key, Key> m = map(A, V, B, W);
            return new Object[] {m.keySet(), m};
        });
        keys("setFromMap", () -> {
            IdentityHashMap<Key, Boolean> m = new IdentityHashMap<>();
            Set<Key> s = Collections.newSetFromMap(m);
            s.add(A);
            s.add(B);
            return new Object[] {s, m};
        });
        Set<Key> made = identity(A, B);
        System.out.println("setFromMap add " + made.add(A) + made.add(C) + made.addAll(List.of(C, D)) + show(made));
        entries();
        values();
        IdentityHashMap<Key, Key> m = map(A, V, B, W);
        @SuppressWarnings("unchecked")
        IdentityHashMap<Key, Key> copy = (IdentityHashMap<Key, Key>) m.clone();
        System.out.println("clone " + (copy != m) + copy.equals(m) + m.equals(copy) + show(copy) + " "
                + copy.containsKey(C) + (copy.hashCode() == m.hashCode()));
        copy.keySet().remove(A);
        copy.put(C, X);
        System.out.println("clone apart " + show(m) + show(copy) + show(copy.keySet()) + show(m.values()));
        Map<Key, Key> plain = new HashMap<>(Map.of(A, V));
        System.out.println("map equals " + m.equals(map(A, V, B, W)) + m.equals(map(A, V, B, X)) + m.equals(plain)
                + map(A, V).equals(plain) + plain.equals(map(A, V)) + m.equals(null));
    }
}
