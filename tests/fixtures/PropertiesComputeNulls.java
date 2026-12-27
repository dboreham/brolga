import java.io.InputStream;
import java.io.Reader;
import java.util.*;
import java.util.function.Consumer;
import java.util.function.Function;

/**
 * Every method of a Properties that writes, with each argument null in turn, outside a computation
 * and during each kind of computation. "q" is the key being computed, absent or present.
 */
public class PropertiesComputeNulls {
    interface Call {
        Object call(Properties p, Map.Entry<Object, Object> held) throws Exception;
    }

    static final Map<String, Call> CALLS = new LinkedHashMap<>();

    static Map<Object, Object> one(Object key, Object value) {
        Map<Object, Object> map = new HashMap<>();
        map.put(key, value);
        return map;
    }

    static void calls() {
        for (String key : new String[] {"q", null}) {
            for (String value : new String[] {"x", null}) {
                String args = "(" + key + ", " + value + ")";
                CALLS.put("put" + args, (p, e) -> p.put(key, value));
                CALLS.put("setProperty" + args, (p, e) -> p.setProperty(key, value));
                CALLS.put("putIfAbsent" + args, (p, e) -> p.putIfAbsent(key, value));
                CALLS.put("remove" + args, (p, e) -> p.remove(key, value));
                CALLS.put("replace" + args, (p, e) -> p.replace(key, value));
                CALLS.put("replace(" + key + ", R, " + value + ")", (p, e) -> p.replace(key, "R", value));
                CALLS.put("replace(" + key + ", " + value + ", y)", (p, e) -> p.replace(key, value, "y"));
                CALLS.put("merge" + args, (p, e) -> p.merge(key, value, (a, b) -> "m"));
                CALLS.put("putAll" + args, (p, e) -> {
                    p.putAll(one(key, value));
                    return "done";
                });
                CALLS.put("entrySet remove" + args,
                        (p, e) -> p.entrySet().remove(new AbstractMap.SimpleEntry<>(key, value)));
            }
            CALLS.put("remove(" + key + ")", (p, e) -> p.remove(key));
            CALLS.put("merge(" + key + ", x, null)", (p, e) -> p.merge(key, "x", null));
            CALLS.put("compute(" + key + ", null)", (p, e) -> p.compute(key, null));
            CALLS.put("compute(" + key + ", f)", (p, e) -> p.compute(key, (k, v) -> null));
            CALLS.put("computeIfAbsent(" + key + ", null)", (p, e) -> p.computeIfAbsent(key, null));
            CALLS.put("computeIfAbsent(" + key + ", f)", (p, e) -> p.computeIfAbsent(key, k -> null));
            CALLS.put("computeIfPresent(" + key + ", null)", (p, e) -> p.computeIfPresent(key, null));
            CALLS.put("computeIfPresent(" + key + ", f)", (p, e) -> p.computeIfPresent(key, (k, v) -> "z"));
            CALLS.put("keySet remove(" + key + ")", (p, e) -> p.keySet().remove(key));
        }
        CALLS.put("putAll(null)", (p, e) -> {
            p.putAll(null);
            return "done";
        });
        CALLS.put("values remove(null)", (p, e) -> p.values().remove(null));
        CALLS.put("entrySet remove(null)", (p, e) -> p.entrySet().remove(null));
        for (String view : new String[] {"keySet", "values", "entrySet"}) {
            Function<Properties, Collection<Object>> of = view(view);
            CALLS.put(view + " removeAll(null)", (p, e) -> of.apply(p).removeAll(null));
            CALLS.put(view + " removeAll([null])", (p, e) -> of.apply(p).removeAll(Arrays.asList((Object) null)));
            CALLS.put(view + " retainAll(null)", (p, e) -> of.apply(p).retainAll(null));
            CALLS.put(view + " removeIf(null)", (p, e) -> of.apply(p).removeIf(null));
        }
        CALLS.put("setValue(null)", (p, e) -> e.setValue(null));
        CALLS.put("replaceAll(null)", (p, e) -> {
            p.replaceAll(null);
            return "done";
        });
        CALLS.put("replaceAll(f giving null)", (p, e) -> {
            p.replaceAll((k, v) -> null);
            return "done";
        });
        CALLS.put("load((Reader) null)", (p, e) -> {
            p.load((Reader) null);
            return "done";
        });
        CALLS.put("load((InputStream) null)", (p, e) -> {
            p.load((InputStream) null);
            return "done";
        });
        CALLS.put("loadFromXML(null)", (p, e) -> {
            p.loadFromXML(null);
            return "done";
        });
    }

    @SuppressWarnings("unchecked")
    static Function<Properties, Collection<Object>> view(String name) {
        return switch (name) {
            case "keySet" -> p -> p.keySet();
            case "values" -> p -> p.values();
            default -> p -> (Collection<Object>) (Collection<?>) p.entrySet();
        };
    }

    static String answer(Call call, Properties p, Map.Entry<Object, Object> held) {
        try {
            return String.valueOf(call.call(p, held));
        } catch (Exception e) {
            return e.getClass().getSimpleName();
        }
    }

    public static void main(String[] args) {
        calls();
        String[] kinds = {"none, absent", "none, present", "computeIfAbsent", "compute absent", "compute present",
            "computeIfPresent", "merge"};
        for (String kind : kinds) {
            for (var entry : CALLS.entrySet()) {
                Properties p = new Properties();
                p.put("other", "o");
                var held = p.entrySet().iterator().next();
                boolean present = kind.equals("none, present") || kind.equals("compute present")
                        || kind.equals("computeIfPresent") || kind.equals("merge");
                if (present) {
                    p.put("q", "R");
                }
                String[] inner = {""};
                Consumer<Object> run = x -> inner[0] = answer(entry.getValue(), p, held);
                Function<Object, Object> body = k -> {
                    run.accept(k);
                    return "R";
                };
                String outer = switch (kind) {
                    case "computeIfAbsent" -> answer((t, e) -> t.computeIfAbsent("q", k -> body.apply(k)), p, held);
                    case "compute absent", "compute present" ->
                        answer((t, e) -> t.compute("q", (k, v) -> body.apply(k)), p, held);
                    case "computeIfPresent" -> answer((t, e) -> t.computeIfPresent("q", (k, v) -> body.apply(k)), p, held);
                    case "merge" -> answer((t, e) -> t.merge("q", "n", (a, b) -> body.apply(a)), p, held);
                    default -> {
                        run.accept(null);
                        yield "-";
                    }
                };
                System.out.println(kind + ", " + entry.getKey() + ": " + inner[0] + ", " + outer + " " + new TreeMap<>(p));
            }
        }
    }
}
