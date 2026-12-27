import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Map;

import com.sun.net.httpserver.Headers;

/** Every call that would change {@code Headers.of(...)}, on each kind it is made from. */
public class HttpHeadersFixed {
    interface Change {
        void apply(Headers headers);
    }

    static <T> void removeFirst(Iterable<T> view) {
        Iterator<T> each = view.iterator();
        each.next();
        each.remove();
    }

    static Map<String, Change> changes() {
        Map<String, Change> changes = new java.util.LinkedHashMap<>();
        changes.put("add", h -> h.add("A", "2"));
        changes.put("add new", h -> h.add("B", "2"));
        changes.put("set", h -> h.set("A", "2"));
        changes.put("put", h -> h.put("B", List.of("2")));
        changes.put("putAll", h -> h.putAll(Map.of("B", List.of("2"))));
        changes.put("putIfAbsent", h -> h.putIfAbsent("B", List.of("2")));
        changes.put("remove", h -> h.remove("a"));
        changes.put("remove pair", h -> h.remove("A", List.of("1")));
        changes.put("replace", h -> h.replace("A", List.of("2")));
        changes.put("replace pair", h -> h.replace("A", List.of("1"), List.of("2")));
        changes.put("replaceAll", h -> h.replaceAll((k, v) -> List.of("2")));
        changes.put("clear", h -> h.clear());
        changes.put("compute", h -> h.compute("A", (k, v) -> List.of("2")));
        changes.put("computeIfAbsent", h -> h.computeIfAbsent("B", k -> List.of("2")));
        changes.put("computeIfPresent", h -> h.computeIfPresent("A", (k, v) -> null));
        changes.put("merge", h -> h.merge("A", List.of("2"), (old, more) -> more));
        changes.put("keySet remove", h -> h.keySet().remove("A"));
        changes.put("keySet removeIf", h -> h.keySet().removeIf(k -> true));
        changes.put("keySet retainAll", h -> h.keySet().retainAll(List.of()));
        changes.put("keySet clear", h -> h.keySet().clear());
        changes.put("keySet iterator", h -> removeFirst(h.keySet()));
        changes.put("values remove", h -> h.values().remove(List.of("1")));
        changes.put("values removeIf", h -> h.values().removeIf(v -> true));
        changes.put("values clear", h -> h.values().clear());
        changes.put("values iterator", h -> removeFirst(h.values()));
        changes.put("entrySet removeIf", h -> h.entrySet().removeIf(e -> true));
        changes.put("entrySet clear", h -> h.entrySet().clear());
        changes.put("entrySet iterator", h -> removeFirst(h.entrySet()));
        changes.put("entry setValue",
                h -> h.entrySet().iterator().next().setValue(List.of("2")));
        changes.put("list add", h -> h.get("A").add("2"));
        changes.put("list set", h -> h.get("A").set(0, "2"));
        changes.put("list remove", h -> h.get("A").remove(0));
        changes.put("list clear", h -> h.get("A").clear());
        changes.put("list iterator", h -> removeFirst(h.get("A")));
        changes.put("values' list", h -> h.values().iterator().next().add("2"));
        changes.put("entry's list", h -> h.entrySet().iterator().next().getValue().add("2"));
        return changes;
    }

    public static void main(String[] args) {
        Headers source = new Headers();
        List<String> list = new ArrayList<>(List.of("1"));
        source.put("A", list);
        Map<String, Headers> made = new java.util.LinkedHashMap<>();
        made.put("pairs", Headers.of("A", "1"));
        made.put("map", Headers.of(Map.of("A", List.of("1"))));
        made.put("headers", Headers.of(source));
        made.forEach((kind, headers) -> changes().forEach((name, change) -> {
            String said;
            try {
                change.apply(headers);
                said = "changed or ignored";
            } catch (UnsupportedOperationException refused) {
                said = "refused";
            }
            System.out.println(kind + " " + name + ": " + said + ", " + headers.getFirst("A")
                    + " " + headers.size());
        }));
        list.add("later");
        System.out.println(made.get("headers").get("A") + " " + source.get("A"));
    }
}
