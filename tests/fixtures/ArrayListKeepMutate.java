import java.util.*;
import java.util.function.*;

/**
 * removeAll, retainAll and removeIf of an ArrayList, its sublists and reversed views, when the
 * argument or the filter changes the list, sets an element or throws.
 */
public class ArrayListKeepMutate {
    static final String[] SHAPES = {"it", "sub", "sub.sub", "rev", "rev.sub", "sub.rev"};

    static List<String> view(String shape, List<String> list) {
        return switch (shape) {
            case "sub" -> list.subList(1, list.size() - 1);
            case "sub.sub" -> list.subList(1, list.size() - 1).subList(0, list.size() - 2);
            case "rev" -> list.reversed();
            case "rev.sub" -> list.reversed().subList(1, list.size() - 1);
            case "sub.rev" -> list.subList(1, list.size() - 1).reversed();
            default -> list;
        };
    }

    /** Holds "a", and runs {@code at} when asked about {@code element}. */
    static Collection<Object> asked(String element, boolean answer, Runnable at) {
        return new AbstractCollection<>() {
            @Override public boolean contains(Object o) {
                if (element.equals(o)) {
                    at.run();
                }
                return answer == "a".equals(o);
            }
            @Override public Iterator<Object> iterator() { return List.of().iterator(); }
            @Override public int size() { return 1; }
        };
    }

    /** What the list and the view hold, sorted by name of the exception where one is thrown. */
    static String held(List<String> list) {
        try {
            return list.toString();
        } catch (RuntimeException e) {
            return e.getClass().getSimpleName();
        }
    }

    static String thrown(Supplier<Object> call) {
        try {
            return String.valueOf(call.get());
        } catch (RuntimeException e) {
            return e.getClass().getSimpleName();
        }
    }

    public static void main(String[] args) {
        for (String shape : SHAPES) {
            // A throw from contains() part way: what the list and the views hold afterwards.
            for (String op : new String[] {"removeAll", "retainAll"}) {
                for (String element : new String[] {"a", "b", "d"}) {
                    ArrayList<String> list = new ArrayList<>(List.of("w", "a", "b", "c", "d", "z"));
                    List<String> view = view(shape, list);
                    Collection<Object> other = asked(element, op.equals("retainAll"), () -> {
                        throw new IllegalStateException();
                    });
                    String result = thrown(() -> op.equals("retainAll") ? view.retainAll(other)
                            : view.removeAll(other));
                    System.out.println(shape + " " + op + " throws at " + element + " " + result + " "
                            + list + " " + held(view));
                }
            }
            // A set() by the filter, of an element before, at and after the one tested.
            for (int at = 0; at < 6; at++) {
                for (String test : new String[] {"a", "c"}) {
                    for (boolean reject : new boolean[] {false, true}) {
                        ArrayList<String> list = new ArrayList<>(List.of("w", "a", "b", "c", "d", "z"));
                        List<String> view = view(shape, list);
                        int index = at;
                        String result = thrown(() -> view.removeIf(x -> {
                            if (x.equals(test)) {
                                list.set(index, "Z");
                                return reject;
                            }
                            return x.equals("b");
                        }));
                        System.out.println(shape + " removeIf set " + at + " at " + test + " " + reject + " "
                                + result + " " + list + " " + held(view));
                    }
                }
            }
            // A change by the filter, at the last element too, and a stale or an empty view.
            for (String at : new String[] {"a", "d", "w", "z"}) {
                for (boolean reject : new boolean[] {false, true}) {
                    ArrayList<String> list = new ArrayList<>(List.of("w", "a", "b", "c", "d", "z"));
                    List<String> view = view(shape, list);
                    boolean[] done = {false};
                    String result = thrown(() -> view.removeIf(x -> {
                        if (x.equals(at)) {
                            done[0] = true;
                            list.add("x");
                        }
                        return reject;
                    }));
                    System.out.println(shape + " removeIf add at " + at + " " + reject + " " + result
                            + (done[0] ? "" : " " + list));
                }
            }
            ArrayList<String> list = new ArrayList<>(List.of("w", "a", "b", "c", "d", "z"));
            List<String> view = view(shape, list);
            List<String> none = view.subList(0, 0);
            list.add("x");
            if (!shape.equals("it") && !shape.equals("rev")) {
                System.out.println(shape + " stale " + thrown(() -> view.removeIf(x -> true)) + " "
                        + thrown(() -> view.removeAll(List.of())) + " " + thrown(() -> view.retainAll(List.of())));
            }
            System.out.println(shape + " stale empty " + thrown(() -> none.removeIf(x -> true)) + " "
                    + thrown(() -> none.removeAll(List.of())) + " " + thrown(() -> none.retainAll(List.of())));
        }
    }
}
