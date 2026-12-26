import java.util.*;
import java.util.concurrent.*;

/** Which exceptions from the other map or a value's equals ConcurrentSkipListMap.equals lets out. */
public class SkipListThrowsProbe {
    static RuntimeException toThrow;

    static void boom(boolean when) {
        if (when) {
            throw toThrow;
        }
    }

    public static void main(String[] args) {
        for (RuntimeException x : new RuntimeException[] {new ClassCastException(), new NullPointerException(),
                new IllegalStateException()}) {
            toThrow = x;
            for (String where : new String[] {"entrySet", "next", "getKey", "get", "equals"}) {
                Object value = new Object() {
                    @Override
                    public boolean equals(Object o) {
                        boom(where.equals("equals"));
                        return true;
                    }
                };
                ConcurrentSkipListMap<Object, Object> m = new ConcurrentSkipListMap<>();
                m.put(1, value);
                Map<Object, Object> other = new AbstractMap<>() {
                    @Override
                    public Object get(Object k) {
                        boom(where.equals("get"));
                        return value;
                    }

                    @Override
                    public Set<Map.Entry<Object, Object>> entrySet() {
                        boom(where.equals("entrySet"));
                        Set<Map.Entry<Object, Object>> set = new HashSet<>();
                        set.add(new AbstractMap.SimpleEntry<>((Object) 1, value) {
                            @Override
                            public Object getKey() {
                                boom(where.equals("getKey"));
                                return super.getKey();
                            }

                            @Override
                            public int hashCode() {
                                return 0;
                            }
                        });
                        return set;
                    }
                };
                for (boolean view : new boolean[] {false, true}) {
                    String r;
                    try {
                        r = "" + (view ? m.tailMap(0) : m).equals(other);
                    } catch (RuntimeException e) {
                        r = "threw " + e.getClass().getSimpleName();
                    }
                    System.out.println(x.getClass().getSimpleName() + " from " + where + (view ? " view: " : " whole: ") + r);
                }
            }
        }
    }
}
