import java.util.*;

/** Whether `putAll` on a checked map adds the good entries before it refuses a bad one. */
public class CheckedPutAll {
    @SuppressWarnings({"unchecked", "rawtypes"})
    static void run(String name, Map<String, Integer> inner, Map raw) {
        Map<String, Integer> checked = Collections.checkedMap(inner, String.class, Integer.class);
        try {
            checked.putAll(raw);
            System.out.println(name + ": returned " + inner);
        } catch (RuntimeException e) {
            System.out.println(name + ": " + e.getClass().getName() + " " + inner);
        }
    }

    public static void main(String[] args) {
        Map<Object, Object> badValue = new LinkedHashMap<>();
        badValue.put("a", 1);
        badValue.put("b", "two");
        badValue.put("c", 3);
        Map<Object, Object> badKey = new LinkedHashMap<>();
        badKey.put("a", 1);
        badKey.put(2, 2);
        for (Map<String, Integer> inner : List.of(new HashMap<String, Integer>(), new TreeMap<String, Integer>())) {
            run("bad value", inner, badValue);
            run("bad key", inner, badKey);
            run("good", inner, new LinkedHashMap<>(Map.of("z", 9)));
        }
        run("null map", new HashMap<>(), null);
        Map<String, Integer> refusing = new HashMap<>() {
            @Override public Integer put(String k, Integer v) { System.out.println("put " + k); return super.put(k, v); }
            @Override public void putAll(Map<? extends String, ? extends Integer> m) { System.out.println("putAll " + m); super.putAll(m); }
        };
        run("which method", refusing, new LinkedHashMap<>(Map.of("z", 9)));
    }
}
