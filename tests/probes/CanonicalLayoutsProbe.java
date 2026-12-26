import java.lang.foreign.*;
import java.util.*;

// What NativeLinker.canonicalLayouts() answers beyond its entries.
public class CanonicalLayoutsProbe {
    interface Action { Object run() throws Throwable; }

    static void t(String name, Action action) {
        try {
            System.out.println(name + " = " + action.run());
        } catch (Throwable e) {
            System.out.println(name + " ! " + e.getClass().getName() + ": " + e.getMessage());
        }
    }

    public static void main(String[] args) {
        Linker linker = Linker.nativeLinker();
        Map<String, MemoryLayout> map = linker.canonicalLayouts();

        System.out.println("-- identity");
        t("same map", () -> map == linker.canonicalLayouts());
        t("same map through nativeLinker", () -> map == Linker.nativeLinker().canonicalLayouts());

        System.out.println("-- layouts");
        ValueLayout[] constants = {ValueLayout.JAVA_BOOLEAN, ValueLayout.JAVA_BYTE, ValueLayout.JAVA_CHAR,
                ValueLayout.JAVA_SHORT, ValueLayout.JAVA_INT, ValueLayout.JAVA_LONG, ValueLayout.JAVA_FLOAT,
                ValueLayout.JAVA_DOUBLE, ValueLayout.ADDRESS};
        for (Map.Entry<String, MemoryLayout> e : new TreeMap<>(map).entrySet()) {
            ValueLayout v = (ValueLayout) e.getValue();
            String equal = "none";
            String identical = "none";
            for (ValueLayout c : constants) {
                if (c.equals(v)) equal = c.toString();
                if (c == v) identical = c.toString();
            }
            System.out.println(e.getKey() + ": " + v + " align " + v.byteAlignment() + " order " + v.order()
                    + " name " + v.name() + " equals " + equal + " is " + identical
                    + (v instanceof AddressLayout a ? " target " + a.targetLayout() : ""));
        }

        System.out.println("-- absent and null");
        t("get unsigned int", () -> map.get("unsigned int"));
        t("get null", () -> map.get(null));
        t("containsKey null", () -> map.containsKey(null));
        t("containsValue null", () -> map.containsValue(null));
        t("getOrDefault null", () -> map.getOrDefault(null, ValueLayout.JAVA_INT));
        t("keySet contains null", () -> map.keySet().contains(null));
        t("values contains null", () -> map.values().contains(null));
        t("get other type", () -> map.get(1));

        System.out.println("-- changes");
        t("put", () -> map.put("x", ValueLayout.JAVA_INT));
        t("put null", () -> map.put(null, null));
        t("remove present", () -> map.remove("int"));
        t("remove absent", () -> map.remove("x"));
        t("putAll empty", () -> { map.putAll(Map.of()); return "done"; });
        t("clear", () -> { map.clear(); return "done"; });
        t("putIfAbsent present", () -> map.putIfAbsent("int", ValueLayout.JAVA_INT));
        t("computeIfAbsent present", () -> map.computeIfAbsent("int", k -> ValueLayout.JAVA_INT));
        t("computeIfPresent absent", () -> map.computeIfPresent("x", (k, v) -> v));
        t("merge", () -> map.merge("int", ValueLayout.JAVA_INT, (a, b) -> a));
        t("replaceAll", () -> { map.replaceAll((k, v) -> v); return "done"; });
        t("entry setValue", () -> map.entrySet().iterator().next().setValue(ValueLayout.JAVA_INT));
        t("keySet remove absent", () -> map.keySet().remove("x"));
        t("values removeIf none", () -> map.values().removeIf(v -> false));
        t("iterator remove", () -> {
            Iterator<String> it = map.keySet().iterator();
            it.next();
            it.remove();
            return "done";
        });

        System.out.println("-- as a map");
        t("size", () -> map.size());
        t("equals a copy", () -> map.equals(new HashMap<>(map)) && new HashMap<>(map).equals(map));
        t("hash as a copy", () -> map.hashCode() == new HashMap<>(map).hashCode());
        t("copyOf is it", () -> Map.copyOf(map) == map);
        t("serializable", () -> map instanceof java.io.Serializable);
        System.out.println("-- order");
        System.out.println(String.join(",", map.keySet()));
    }
}
