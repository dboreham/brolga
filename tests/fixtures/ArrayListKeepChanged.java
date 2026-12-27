import java.util.*;
import java.util.function.*;

/**
 * removeAll and retainAll of an ArrayList and its sublists when contains() changes the list: each
 * must throw, with the list as the change alone leaves it. The JVM does not promise the latter, so
 * the test reads this program's lines and compares nothing with it.
 */
public class ArrayListKeepChanged {
    static ArrayList<String> fresh() {
        return new ArrayList<>(List.of("w", "a", "b", "c", "d", "z"));
    }

    public static void main(String[] args) {
        Map<String, Consumer<ArrayList<String>>> changes = new LinkedHashMap<>();
        changes.put("add", l -> l.add("x"));
        changes.put("remove", l -> l.remove(0));
        changes.put("remove and add", l -> l.add(l.remove(0)));
        changes.put("clear", l -> l.clear());
        changes.put("clear and trim", l -> {
            l.clear();
            l.trimToSize();
        });
        changes.put("sort", l -> l.sort(null));
        for (String shape : new String[] {"it", "sub", "sub.sub"}) {
            for (boolean retain : new boolean[] {false, true}) {
                changes.forEach((name, change) -> {
                    for (String element : new String[] {"a", "b", "d"}) {
                        ArrayList<String> list = fresh();
                        List<String> view = switch (shape) {
                            case "sub" -> list.subList(1, 5);
                            case "sub.sub" -> list.subList(1, 5).subList(0, 4);
                            default -> list;
                        };
                        Collection<String> other = new AbstractCollection<>() {
                            @Override public boolean contains(Object o) {
                                if (element.equals(o)) {
                                    change.accept(list);
                                }
                                // Rejects "a", "b" and "d" in turn, so elements wait to move.
                                return retain != (o.equals("a") || o.equals("c"));
                            }
                            @Override public Iterator<String> iterator() { return Collections.emptyIterator(); }
                            @Override public int size() { return 1; }
                        };
                        String result = "returned";
                        try {
                            if (retain) {
                                view.retainAll(other);
                            } else {
                                view.removeAll(other);
                            }
                        } catch (RuntimeException e) {
                            result = e.getClass().getSimpleName();
                        }
                        ArrayList<String> expected = fresh();
                        change.accept(expected);
                        System.out.println(shape + " " + (retain ? "retainAll " : "removeAll ") + name + " at "
                                + element + " " + result + " intact=" + list.equals(expected));
                    }
                });
            }
        }
    }
}
