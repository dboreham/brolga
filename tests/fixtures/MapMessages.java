import java.util.*;
import java.util.function.*;

/**
 * The exceptions that the maps, sets and collection factories throw, with their messages, and
 * whether nCopies is serializable.
 */
public class MapMessages {
    static void t(String name, Supplier<Object> body) {
        String out;
        try {
            out = String.valueOf(body.get());
        } catch (NullPointerException e) {
            out = "NullPointerException";
        } catch (RuntimeException e) {
            out = e.getClass().getSimpleName() + ": " + e.getMessage();
        }
        System.out.println(name + " -> " + out);
    }

    enum Color {
        RED, GREEN
    }

    enum Nothing {
    }

    public static void main(String[] args) {
        constructors();
        indexes();
        factories();
        wrappers();
        ranges();
    }

    static void constructors() {
        t("HashMap(-1)", () -> new HashMap<>(-1));
        t("HashMap load 0", () -> new HashMap<>(1, 0f));
        t("HashMap load -1", () -> new HashMap<>(1, -1f));
        t("HashMap load NaN", () -> new HashMap<>(1, Float.NaN));
        t("HashMap both bad", () -> new HashMap<>(-1, -1f));
        t("newHashMap", () -> HashMap.newHashMap(-1));
        t("newHashSet", () -> HashSet.newHashSet(-1));
        t("newLinkedHashMap", () -> LinkedHashMap.newLinkedHashMap(-1));
        t("newLinkedHashSet", () -> LinkedHashSet.newLinkedHashSet(-1));
        t("HashSet(null)", () -> new HashSet<>((Collection<String>) null));
        t("LinkedHashSet(null)", () -> new LinkedHashSet<>((Collection<String>) null));
        t("EnumMap of an empty map", () -> new EnumMap<Color, Integer>(new HashMap<Color, Integer>()));
        t("EnumSet.copyOf nothing", () -> EnumSet.copyOf(new ArrayList<Color>()));
        t("EnumSet.complementOf no constants", () -> EnumSet.complementOf(EnumSet.noneOf(Nothing.class)));
        t("newSetFromMap of a full map", () -> Collections.newSetFromMap(new HashMap<>(Map.of("a", true))));
        t("newSequencedSetFromMap of a full map",
                () -> Collections.newSequencedSetFromMap(new LinkedHashMap<>(Map.of("a", true))));
        t("copy into a shorter list", () -> {
            Collections.copy(new ArrayList<>(List.of(1)), List.of(1, 2));
            return "";
        });
    }

    static void indexes() {
        for (int i : new int[] {-1, 0, 1, 3}) {
            t("emptyList.get " + i, () -> Collections.emptyList().get(i));
        }
        for (int i : new int[] {-1, 1}) {
            t("singletonList.get " + i, () -> Collections.singletonList("a").get(i));
        }
        t("List.of(2).get", () -> List.of("a", "b").get(2));
        t("List.of(2).get -1", () -> List.of("a", "b").get(-1));
        t("List.of(3).get", () -> List.of("a", "b", "c").get(3));
        t("nCopies(-1)", () -> Collections.nCopies(-1, "a"));
        t("nCopies.get", () -> Collections.nCopies(3, "a").get(3));
        t("nCopies.get -1", () -> Collections.nCopies(3, "a").get(-1));
        t("nCopies(0).get", () -> Collections.nCopies(0, "a").get(0));
        t("nCopies serializable", () -> Collections.nCopies(1, "a") instanceof java.io.Serializable);
        t("nCopies", () -> {
            var c = Collections.nCopies(3, "a");
            return "" + c + c.subList(1, 3) + (c instanceof RandomAccess) + c.hashCode() + c.indexOf("a")
                    + c.lastIndexOf("a") + c.contains("b");
        });
    }

    static void factories() {
        t("Set.of twice", () -> Set.of("a", "a"));
        t("Set.of three", () -> Set.of("a", "b", "a"));
        t("Set.of array", () -> Set.of(new String[] {"a", "b", "a"}));
        t("Set.of null", () -> Set.of("a", "b", null));
        t("Map.of two", () -> Map.of("a", 1, "a", 2));
        t("Map.of three", () -> Map.of("a", 1, "b", 2, "a", 3));
        t("Map.ofEntries", () -> Map.ofEntries(Map.entry("a", 1), Map.entry("b", 2), Map.entry("a", 3)));
        t("Map.of null key", () -> Map.of("a", 1, "b", 2, null, 3));
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    static void wrappers() {
        t("checked collection", () -> ((Collection) Collections.checkedCollection(new ArrayList<>(), Integer.class)).add("s"));
        t("checked collection null", () -> Collections.checkedCollection(new ArrayList<>(), Integer.class).add(null));
        t("checked list set",
                () -> ((List) Collections.checkedList(new ArrayList<>(List.of(1)), Integer.class)).set(0, 2L));
        t("checked set", () -> ((Set) Collections.checkedSet(new HashSet<>(), Number.class)).add("s"));
        t("checked map key", () -> ((Map) checkedMap()).put("k", "v"));
        t("checked map value", () -> ((Map) checkedMap()).put(1, 2));
        t("checked map both", () -> ((Map) checkedMap()).put("k", 2));
        t("checked map nulls", () -> checkedMap().put(null, null));
        t("checked map putAll", () -> {
            var m = checkedMap();
            var source = new LinkedHashMap();
            source.put(1, "a");
            source.put(2, 3);
            try {
                m.putAll(source);
                return m;
            } catch (ClassCastException e) {
                return e.getMessage() + " " + m;
            }
        });
        t("checked map setValue", () -> {
            Map m = checkedMap();
            m.put(1, "a");
            return ((Map.Entry) m.entrySet().iterator().next()).setValue(5);
        });
        t("checked map merge", () -> ((Map) checkedMap()).merge(1, 5, (a, b) -> a));
    }

    static Map<Integer, String> checkedMap() {
        return Collections.checkedMap(new HashMap<>(), Integer.class, String.class);
    }

    static NavigableMap<String, Integer> letters() {
        var m = new TreeMap<String, Integer>();
        for (String s : new String[] {"d", "b", "f", "a", "c", "e", "g"}) {
            m.put(s, 0);
        }
        return m;
    }

    static void ranges() {
        t("view put outside", () -> letters().headMap("c", false).put("x", 1));
        t("view put null outside", () -> letters().headMap("c", false).put("x", null));
        t("view putIfAbsent outside", () -> letters().headMap("c", false).putIfAbsent("x", 1));
        t("view putIfAbsent null outside", () -> letters().headMap("c", false).putIfAbsent("x", null));
        t("view putIfAbsent of a key behind the range", () -> letters().headMap("c", false).putIfAbsent("d", 1));
        t("view merge outside", () -> letters().headMap("c", false).merge("x", 1, (a, b) -> a));
        t("view merge of a key behind the range", () -> letters().headMap("c", false).merge("d", 1, (a, b) -> a));
        t("view computeIfAbsent outside", () -> letters().headMap("c", false).computeIfAbsent("x", k -> null));
        t("view computeIfAbsent value outside", () -> letters().headMap("c", false).computeIfAbsent("x", k -> 1));
        t("view compute outside", () -> letters().headMap("c", false).compute("x", (k, v) -> null));
        t("view compute value outside", () -> letters().headMap("c", false).compute("x", (k, v) -> 1));
        t("narrow to outside", () -> letters().subMap("b", "f").subMap("c", "g"));
        t("narrow descending from outside",
                () -> letters().descendingMap().subMap("f", true, "b", true).subMap("g", true, "c", true));
        t("narrow descending to outside",
                () -> letters().descendingMap().subMap("f", true, "b", true).subMap("c", true, "a", true));
        t("narrow descending head", () -> letters().descendingMap().subMap("f", true, "b", true).headMap("a", true));
        t("narrow descending tail", () -> letters().descendingMap().subMap("f", true, "b", true).tailMap("g", true));
        for (String key : new String[] {"a", "b", "c", "f", "g"}) {
            for (boolean inclusive : new boolean[] {false, true}) {
                t("narrow " + key + " " + inclusive, () -> {
                    var v = letters().subMap("b", false, "f", false);
                    var out = new StringBuilder();
                    for (String kind : new String[] {"sub", "head", "tail"}) {
                        try {
                            out.append(switch (kind) {
                                case "sub" -> v.subMap(key, inclusive, key, inclusive);
                                case "head" -> v.headMap(key, inclusive);
                                default -> v.tailMap(key, inclusive);
                            }).append(' ');
                        } catch (IllegalArgumentException e) {
                            out.append(e.getMessage()).append(' ');
                        }
                    }
                    return out;
                });
            }
        }
    }
}
