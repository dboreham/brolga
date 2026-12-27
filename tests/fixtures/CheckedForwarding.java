import java.util.AbstractList;
import java.util.AbstractMap;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashSet;
import java.util.LinkedList;
import java.util.List;
import java.util.ListIterator;
import java.util.Map;
import java.util.Queue;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.function.Consumer;
import java.util.function.IntFunction;
import java.util.function.Predicate;
import java.util.function.Supplier;
import java.util.function.UnaryOperator;

/** What the checked collection, set, list and map entry set hand on, their iterators, and their null arguments. */
public class CheckedForwarding {
    static final class Logged extends ArrayList<Integer> {
        @Override
        public void forEach(Consumer<? super Integer> action) {
            System.out.println("  forEach");
            super.forEach(action);
        }

        @Override
        public boolean removeIf(Predicate<? super Integer> filter) {
            System.out.println("  removeIf");
            return super.removeIf(filter);
        }

        @Override
        public <T> T[] toArray(IntFunction<T[]> generator) {
            System.out.println("  toArray");
            return super.toArray(generator);
        }

        @Override
        public void replaceAll(UnaryOperator<Integer> operator) {
            System.out.println("  replaceAll");
            super.replaceAll(operator);
        }

        @Override
        public void sort(Comparator<? super Integer> comparator) {
            System.out.println("  sort");
            super.sort(comparator);
        }
    }

    static final class Entries extends HashSet<Map.Entry<String, Integer>> {
        @Override
        public Iterator<Map.Entry<String, Integer>> iterator() {
            Iterator<Map.Entry<String, Integer>> inner = super.iterator();
            return new Iterator<>() {
                public boolean hasNext() {
                    return inner.hasNext();
                }

                public Map.Entry<String, Integer> next() {
                    return inner.next();
                }

                @Override
                public void forEachRemaining(Consumer<? super Map.Entry<String, Integer>> action) {
                    System.out.println("  entries forEachRemaining");
                    inner.forEachRemaining(action);
                }
            };
        }

        @Override
        public boolean isEmpty() {
            System.out.println("  isEmpty");
            return super.isEmpty();
        }

        @Override
        public int hashCode() {
            System.out.println("  hashCode");
            return super.hashCode();
        }

        @Override
        public String toString() {
            System.out.println("  toString");
            return "wrapped";
        }
    }

    static void show(String label, Supplier<Object> action) {
        try {
            System.out.println(label + ": " + action.get());
        } catch (NullPointerException e) {
            System.out.println(label + ": NullPointerException");
        } catch (RuntimeException e) {
            System.out.println(label + ": " + e.getClass().getSimpleName() + " " + e.getMessage());
        }
    }

    static void refused(Collection<Integer> inner, Class<Integer> type) {
        try {
            Collections.checkedCollection(inner, type);
        } catch (NullPointerException e) {
            System.out.println("refused: " + e.getMessage());
        }
    }

    /** A list whose iterators are all list iterators that say when they are handed the rest of a walk. */
    static final class Walked extends AbstractList<Integer> {
        final List<Integer> items = new ArrayList<>();

        @Override
        public Integer get(int index) {
            return items.get(index);
        }

        @Override
        public int size() {
            return items.size();
        }

        @Override
        public void add(int index, Integer item) {
            items.add(index, item);
        }

        @Override
        public Integer remove(int index) {
            return items.remove(index);
        }

        @Override
        public Iterator<Integer> iterator() {
            return listIterator(0);
        }

        @Override
        public ListIterator<Integer> listIterator(int index) {
            ListIterator<Integer> inner = items.listIterator(index);
            return new ListIterator<>() {
                public boolean hasNext() {
                    return inner.hasNext();
                }

                public Integer next() {
                    System.out.println("  next");
                    return inner.next();
                }

                public boolean hasPrevious() {
                    return inner.hasPrevious();
                }

                public Integer previous() {
                    return inner.previous();
                }

                public int nextIndex() {
                    return inner.nextIndex();
                }

                public int previousIndex() {
                    return inner.previousIndex();
                }

                public void remove() {
                    System.out.println("  remove");
                    inner.remove();
                }

                public void set(Integer item) {
                    inner.set(item);
                }

                public void add(Integer item) {
                    inner.add(item);
                }

                @Override
                public void forEachRemaining(Consumer<? super Integer> action) {
                    System.out.println("  forEachRemaining");
                    inner.forEachRemaining(action);
                }
            };
        }
    }

    static <T> void walk(String label, Iterator<T> iterator) {
        System.out.println(label + " ListIterator " + (iterator instanceof ListIterator));
        show(" remove first", () -> {
            iterator.remove();
            return "ok";
        });
        show(" next", iterator::next);
        show(" remove", () -> {
            iterator.remove();
            return "ok";
        });
        show(" remove again", () -> {
            iterator.remove();
            return "ok";
        });
        show(" next", iterator::next);
        show(" forEachRemaining", () -> {
            iterator.forEachRemaining(x -> System.out.println("  got " + x));
            return "ok";
        });
        // A walked-out tree's descending iterator answers null by its own rule, not the wrapper's.
        if (!label.equals("descendingIterator")) {
            show(" forEachRemaining null", () -> {
                iterator.forEachRemaining(null);
                return "ok";
            });
        }
        show(" next at end", iterator::next);
    }

    static <C extends Collection<Integer>> C filled(C c) {
        c.add(1);
        c.add(2);
        c.add(3);
        return c;
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    static void iterators() {
        Class<Integer> type = Integer.class;
        walk("collection", Collections.checkedCollection(filled(new Walked()), type).iterator());
        walk("list", Collections.checkedList(filled(new Walked()), type).iterator());
        walk("subList", Collections.checkedList(filled(new ArrayList<>()), type).subList(0, 3).iterator());
        walk("reversed", Collections.checkedList(filled(new LinkedList<>()), type).reversed().iterator());
        walk("set", Collections.checkedSet(filled(new LinkedHashSet<>()), type).iterator());
        walk("queue", Collections.checkedQueue(filled(new LinkedList<>()), type).iterator());
        walk("sortedSet", Collections.checkedSortedSet(filled(new TreeSet<>()), type).iterator());
        walk("navigableSet", Collections.checkedNavigableSet(filled(new TreeSet<>()), type).iterator());
        walk("descendingIterator", Collections.checkedNavigableSet(filled(new TreeSet<>()), type).descendingIterator());
        walk("listIterator", Collections.checkedList(filled(new Walked()), type).listIterator());

        // The reported program, through each wrapper of a list whose iterator is a list iterator.
        List<Integer> inner = new LinkedList<>(List.of(1));
        for (Collection<Integer> c : List.of(Collections.checkedList(inner, type),
                Collections.checkedCollection(inner, type), Collections.checkedQueue((Queue<Integer>) inner, type))) {
            try {
                ((ListIterator) c.iterator()).add("bad");
                System.out.println("iterator add: added");
            } catch (ClassCastException e) {
                System.out.println("iterator add: ClassCastException");
            }
        }
        System.out.println(inner);

        Map<String, Integer> map = Collections.checkedMap(new TreeMap<>(Map.of("a", 1, "b", 2)), String.class, type);
        Iterator<Map.Entry<String, Integer>> entries = map.entrySet().iterator();
        entries.next();
        entries.forEachRemaining(entry -> show("entry setValue", () -> ((Map.Entry) entry).setValue("x")));
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    public static void main(String[] args) {
        iterators();
        refused(null, Integer.class);
        refused(new ArrayList<>(), null);
        refused(null, null);
        List<Integer> inner = new Logged();
        List<Integer> list = Collections.checkedList(inner, Integer.class);
        Collection<Integer> collection = Collections.checkedCollection(inner, Integer.class);
        list.add(3);
        list.add(1);
        list.add(2);
        for (Collection<Integer> c : List.of(list, collection)) {
            c.forEach(x -> {});
            show("removeIf", () -> c.removeIf(x -> x == 9));
            show("toArray", () -> c.toArray(Integer[]::new).length);
        }
        list.sort(null);
        System.out.println(list);
        show("replaceAll bad", () -> {
            list.replaceAll((UnaryOperator) x -> (Integer) x == 2 ? "s" : (Object) ((Integer) x * 10));
            return list;
        });
        System.out.println(inner);
        show("replaceAll null", () -> {
            list.replaceAll(null);
            return list;
        });
        show("forEach null", () -> {
            list.forEach(null);
            return list;
        });
        show("removeIf null", () -> list.removeIf(null));

        Entries entries = new Entries();
        entries.add(Map.entry("a", 1));
        Map<String, Integer> map = Collections.checkedMap(new AbstractMap<String, Integer>() {
            @Override
            public Set<Map.Entry<String, Integer>> entrySet() {
                return entries;
            }
        }, String.class, Integer.class);
        map.entrySet().iterator().forEachRemaining(entry -> System.out.println("  walked " + entry));
        show("entries isEmpty", () -> map.entrySet().isEmpty());
        show("entries hashCode", () -> map.entrySet().hashCode() != 0);
        show("entries toString", () -> map.entrySet().toString());

        show("collection null", () -> Collections.checkedCollection(null, Integer.class));
        show("collection type null", () -> Collections.checkedCollection(new ArrayList<Integer>(), null));
        show("set null", () -> Collections.checkedSet(null, Integer.class));
        show("list null", () -> Collections.checkedList(null, Integer.class));
        show("list type null", () -> Collections.checkedList(new ArrayList<Integer>(), null));
    }
}
