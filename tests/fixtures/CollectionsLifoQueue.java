import java.util.*;
import java.util.function.*;
import java.util.stream.*;

/** asLifoQueue: the deque call behind each method. */
public class CollectionsLifoQueue {
    static final List<String> LOG = new ArrayList<>();

    static void log(String call) {
        LOG.add(call);
    }

    static void t(String label, Supplier<Object> action) {
        LOG.clear();
        String result;
        try {
            result = String.valueOf(action.get());
        } catch (ClassCastException e) {
            // The messages of a failed comparison name classes and loaders; ours are the wrappers'.
            String message = e.getMessage();
            result = "!! CCE" + (message.startsWith("Attempt") ? ": " + message : "");
        } catch (IllegalArgumentException | IllegalStateException | NullPointerException
                | UnsupportedOperationException | NoSuchElementException | ArrayStoreException
                | ConcurrentModificationException e) {
            result = "!! " + e.getClass().getSimpleName();
        }
        System.out.println(label + " -> " + result + " " + LOG);
    }

    static Object run(Runnable action) {
        action.run();
        return "ok";
    }

    static class Logged implements Deque<Integer> {
        final Deque<Integer> in;
        Logged(Deque<Integer> in) { this.in = in; }
        public int size() { log("size"); return in.size(); }
        public boolean isEmpty() { log("isEmpty"); return in.isEmpty(); }
        public boolean contains(Object o) { log("contains " + o); return in.contains(o); }
        public Iterator<Integer> iterator() { log("iterator"); return in.iterator(); }
        public Object[] toArray() { log("toArray"); return in.toArray(); }
        public <T> T[] toArray(T[] a) { log("toArray(T[])"); return in.toArray(a); }
        public <T> T[] toArray(IntFunction<T[]> f) { log("toArray(f)"); return in.toArray(f); }
        public boolean add(Integer e) { log("add " + e); return in.add(e); }
        public boolean remove(Object o) { log("remove " + o); return in.remove(o); }
        public boolean containsAll(Collection<?> c) { log("containsAll " + c); return in.containsAll(c); }
        public boolean addAll(Collection<? extends Integer> c) { log("addAll " + c); return in.addAll(c); }
        public boolean removeAll(Collection<?> c) { log("removeAll " + c); return in.removeAll(c); }
        public boolean retainAll(Collection<?> c) { log("retainAll " + c); return in.retainAll(c); }
        public boolean removeIf(Predicate<? super Integer> p) { log("removeIf"); return in.removeIf(p); }
        public void clear() { log("clear"); in.clear(); }
        public void forEach(Consumer<? super Integer> a) { log("forEach"); in.forEach(a); }
        public Spliterator<Integer> spliterator() { log("spliterator"); return in.spliterator(); }
        public Stream<Integer> stream() { log("stream"); return in.stream(); }
        public Stream<Integer> parallelStream() { log("parallelStream"); return in.parallelStream(); }
        @Override public boolean equals(Object o) { log("equals"); return in.equals(o); }
        @Override public int hashCode() { log("hashCode"); return in.hashCode(); }
        @Override public String toString() { log("toString"); return in.toString(); }

        public boolean offer(Integer e) { log("offer " + e); return in.offer(e); }
        public Integer remove() { log("remove()"); return in.remove(); }
        public Integer poll() { log("poll"); return in.poll(); }
        public Integer element() { log("element"); return in.element(); }
        public Integer peek() { log("peek"); return in.peek(); }

        public void addFirst(Integer e) { log("addFirst " + e); in.addFirst(e); }
        public void addLast(Integer e) { log("addLast " + e); in.addLast(e); }
        public boolean offerFirst(Integer e) { log("offerFirst " + e); return in.offerFirst(e); }
        public boolean offerLast(Integer e) { log("offerLast " + e); return in.offerLast(e); }
        public Integer removeFirst() { log("removeFirst"); return in.removeFirst(); }
        public Integer removeLast() { log("removeLast"); return in.removeLast(); }
        public Integer pollFirst() { log("pollFirst"); return in.pollFirst(); }
        public Integer pollLast() { log("pollLast"); return in.pollLast(); }
        public Integer getFirst() { log("getFirst"); return in.getFirst(); }
        public Integer getLast() { log("getLast"); return in.getLast(); }
        public Integer peekFirst() { log("peekFirst"); return in.peekFirst(); }
        public Integer peekLast() { log("peekLast"); return in.peekLast(); }
        public boolean removeFirstOccurrence(Object o) { log("removeFirstOccurrence"); return in.removeFirstOccurrence(o); }
        public boolean removeLastOccurrence(Object o) { log("removeLastOccurrence"); return in.removeLastOccurrence(o); }
        public void push(Integer e) { log("push " + e); in.push(e); }
        public Integer pop() { log("pop"); return in.pop(); }
        public Iterator<Integer> descendingIterator() { log("descendingIterator"); return in.descendingIterator(); }
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    static void collection(Supplier<? extends Collection<Integer>> make) {
        t("add", () -> make.get().add(7));
        t("add null", () -> make.get().add(null));
        t("add wrong", () -> ((Collection) make.get()).add("x"));
        t("addAll", () -> make.get().addAll(List.of(7, 8)));
        t("addAll empty", () -> make.get().addAll(List.of()));
        t("addAll wrong", () -> ((Collection) make.get()).addAll(Arrays.asList(7, "x", 2.5)));
        t("addAll null element", () -> make.get().addAll(Arrays.asList(7, null)));
        t("addAll null", () -> make.get().addAll(null));
        t("addAll self", () -> { var c = make.get(); return c.addAll(c); });
        t("remove", () -> make.get().remove((Object) 3));
        t("remove absent", () -> make.get().remove((Object) 30));
        t("remove wrong", () -> make.get().remove("x"));
        t("remove null", () -> make.get().remove((Object) null));
        t("removeAll", () -> make.get().removeAll(List.of(1, 3)));
        t("removeAll null", () -> make.get().removeAll(null));
        t("retainAll", () -> make.get().retainAll(List.of(1)));
        t("retainAll null", () -> make.get().retainAll(null));
        t("removeIf", () -> make.get().removeIf(x -> x == 1));
        t("removeIf null", () -> make.get().removeIf(null));
        t("clear", () -> run(make.get()::clear));
        t("size", () -> make.get().size());
        t("isEmpty", () -> make.get().isEmpty());
        t("contains", () -> make.get().contains(3));
        t("contains wrong", () -> make.get().contains("x"));
        t("containsAll", () -> make.get().containsAll(List.of(1, 3)));
        t("containsAll null", () -> make.get().containsAll(null));
        t("toArray", () -> Arrays.toString(make.get().toArray()));
        t("toArray array", () -> Arrays.toString(make.get().toArray(new Integer[0])));
        t("toArray function", () -> Arrays.toString(make.get().toArray(Integer[]::new)));
        t("toArray null function", () -> make.get().toArray((IntFunction<Integer[]>) null));
        t("toArray wrong array", () -> Arrays.toString(make.get().toArray(new String[0])));
        t("forEach", () -> { var seen = new ArrayList<>(); make.get().forEach(seen::add); return seen; });
        t("forEach null", () -> run(() -> make.get().forEach(null)));
        t("iterator", () -> { var seen = new ArrayList<>(); make.get().iterator().forEachRemaining(seen::add); return seen; });
        t("iterator remove", () -> { var c = make.get(); var i = c.iterator(); i.next(); i.remove(); return c.size(); });
        t("spliterator", () -> { var s = make.get().spliterator(); var seen = new ArrayList<>(); s.tryAdvance(seen::add); s.forEachRemaining(seen::add); return seen; });
        t("characteristics", () -> make.get().spliterator().characteristics());
        t("stream", () -> make.get().stream().map(x -> x * 2).toList());
        t("parallelStream", () -> make.get().parallelStream().count());
        t("toString", () -> make.get().toString());
        t("hashCode of the elements", () -> { var c = make.get(); return c.hashCode() == System.identityHashCode(c) ? "identity" : String.valueOf(c.hashCode()); });
        t("equals self", () -> { var c = make.get(); return c.equals(c); });
        t("equals other", () -> make.get().equals(make.get()));
        t("equals null", () -> make.get().equals(null));
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    static void queue(Supplier<Queue<Integer>> make) {
        t("offer", () -> make.get().offer(7));
        t("offer null", () -> make.get().offer(null));
        t("offer wrong", () -> ((Queue) make.get()).offer("x"));
        t("remove()", () -> make.get().remove());
        t("poll", () -> make.get().poll());
        t("element", () -> make.get().element());
        t("peek", () -> make.get().peek());
        t("order", () -> { var q = make.get(); q.add(8); q.offer(9); return q.poll() + " " + q.peek() + " " + q.remove() + " " + q; });
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    public static void main(String[] args) {
        for (List<Integer> start : List.of(List.<Integer>of(), List.of(1, 3, 5))) {
            System.out.println("== " + start);
            // addAll of the view to itself is refused; the rest of collection() applies as it is.
            Supplier<Queue<Integer>> make =
                    () -> Collections.asLifoQueue(new Logged(new LinkedList<>(start)));
            collection(make);
            queue(make);
        }
        t("array deque null", () -> Collections.asLifoQueue(new ArrayDeque<Integer>()).add(null));
        t("array deque offer null", () -> Collections.asLifoQueue(new ArrayDeque<Integer>()).offer(null));
        t("addAll keeps what came before a null", () -> {
            var deque = new ArrayDeque<Integer>();
            try {
                Collections.asLifoQueue(deque).addAll(Arrays.asList(1, null, 3));
            } catch (NullPointerException e) {
                return "refused " + deque;
            }
            return deque;
        });
        t("null deque", () -> Collections.asLifoQueue(null));
        Queue<Integer> q = Collections.asLifoQueue(new ArrayDeque<>());
        System.out.println((q instanceof AbstractQueue) + " " + (q instanceof Deque) + " " + (q instanceof SequencedCollection));
    }
}
