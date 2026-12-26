import java.lang.reflect.*;
import java.util.*;
import java.util.function.*;
import java.util.stream.*;

/**
 * Where mapMulti's neighbours differ from the JVM, mostly with flatMap too: an iterator or spliterator
 * after a throw, forEachRemaining, concat reading a half. The "other stream" cases show that the
 * interface's default checks its mapper at once; they need Proxy, so they run on the JVM alone.
 * Take them out of main to compile the rest.
 */
public class MapMultiCorners {
    static final StringBuilder log = new StringBuilder();
    static void say(String s) { log.append(s).append(' '); }
    static void run(String name, Supplier<Object> body) {
        Object result;
        try { result = body.get(); } catch (Throwable t) {
            result = t.getClass().getSimpleName() + (t.getMessage() == null ? "" : "(" + t.getMessage() + ")");
        }
        System.out.println(name + ": " + result + " | " + log);
        log.setLength(0);
    }
    static <T> void drain(Iterator<T> it, int n) {
        for (int i = 0; i < n; i++) {
            try {
                if (!it.hasNext()) { say("end"); continue; }
                say("got" + it.next());
            } catch (RuntimeException e) { say("!" + e.getMessage()); }
        }
    }
    static BiConsumer<Integer, Consumer<Integer>> thrower(int at) {
        return (x, d) -> {
            say("m" + x);
            d.accept(x * 10);
            d.accept(x * 10 + 1);
            if (x == at) throw new IllegalStateException("boom");
        };
    }
    static void fm(String name, Supplier<Stream<Integer>> s) {
        run(name + " spliterator all", () -> { s.get().peek(x -> say("p" + x)).spliterator().forEachRemaining(x -> say("got" + x)); return ""; });
        run(name + " spliterator one then all", () -> {
            Spliterator<Integer> sp = s.get().peek(x -> say("p" + x)).spliterator();
            sp.tryAdvance(x -> say("got" + x));
            say("then");
            sp.forEachRemaining(x -> say("got" + x));
            return "";
        });
        run(name + " iterator forEachRemaining", () -> { s.get().peek(x -> say("p" + x)).iterator().forEachRemaining(x -> say("got" + x)); return ""; });
        run(name + " concat iterator", () -> Stream.concat(s.get(), Stream.of(7)).peek(x -> say("q" + x)).iterator().next());
        run(name + " concat findFirst", () -> Stream.concat(s.get(), Stream.of(7)).peek(x -> say("q" + x)).findFirst());
        run(name + " concat forEach", () -> { Stream.concat(s.get(), Stream.of(7)).forEach(x -> say("e" + x)); return ""; });
        run(name + " concat limit iterator", () -> { drain(Stream.concat(s.get(), Stream.of(7)).peek(x -> say("q" + x)).limit(1).iterator(), 3); return ""; });
    }
    static Stream<Integer> flat() {
        return Stream.of(1).flatMap(x -> Stream.of(10, 11, 12).peek(i -> say("i" + i)));
    }
    static void show(String name, Object o) {
        System.out.println(name + ": " + o + " | " + log);
        log.setLength(0);
    }

    public static void main(String[] args) {
        show("concat flatMap findFirst", Stream.concat(flat(), Stream.of(7)).peek(x -> say("q" + x)).findFirst());
        show("concat flatMap takeWhile", Stream.concat(flat(), Stream.of(7)).takeWhile(x -> { say("t" + x); return x != 11; }).toList());
        Iterator<Integer> it = flat().gather(Gatherer.<Integer, int[], Integer>ofSequential(() -> new int[1],
                (s, x, d) -> { say("g" + x); d.push(x); return ++s[0] != 2; }, (s, d) -> say("fin"))).iterator();
        show("flatMap gather iterator", it.next());
        run("throw iterator 1 of 2", () -> { drain(Stream.of(1, 2).mapMulti(thrower(1)).iterator(), 4); return ""; });
        run("throw iterator 2 of 3", () -> { drain(Stream.of(1, 2, 3).mapMulti(thrower(2)).iterator(), 6); return ""; });
        run("throw iterator only", () -> { drain(Stream.of(1).mapMulti(thrower(1)).iterator(), 3); return ""; });
        run("throw iterator peek", () -> { drain(Stream.of(1, 2).mapMulti(thrower(1)).peek(x -> say("p" + x)).iterator(), 4); return ""; });
        run("stage throw iterator", () -> {
            drain(Stream.of(1, 2).<Integer>mapMulti((x, d) -> { d.accept(x * 10); d.accept(x * 10 + 1); d.accept(x * 10 + 2); })
                    .peek(x -> { if (x == 11) throw new IllegalStateException("stage"); }).iterator(), 6);
            return "";
        });
        run("throw spliterator", () -> {
            Spliterator<Integer> sp = Stream.of(1, 2).mapMulti(thrower(1)).spliterator();
            for (int i = 0; i < 4; i++) {
                try { say("" + sp.tryAdvance(x -> say("got" + x))); } catch (RuntimeException e) { say("!" + e.getMessage()); }
            }
            return "";
        });
        run("throw int iterator", () -> {
            drain(IntStream.of(1, 2).mapMulti((x, d) -> { d.accept(x * 10); if (x == 1) throw new IllegalStateException("boom"); }).iterator(), 4);
            return "";
        });
        run("throw flatMap iterator", () -> {
            drain(Stream.of(1, 2).flatMap(x -> Stream.of(x * 10, x * 10 + 1, x * 10 + 2))
                    .peek(x -> { if (x == 11) throw new IllegalStateException("stage"); }).iterator(), 6);
            return "";
        });
        fm("flatMap", () -> Stream.of(1, 2).flatMap(x -> { say("m" + x); return Stream.of(x * 10, x * 10 + 1); }));
        fm("mapMulti", () -> Stream.of(1, 2).<Integer>mapMulti((x, d) -> { say("m" + x); d.accept(x * 10); d.accept(x * 10 + 1); say("/m" + x); }));
        run("mapConcurrent", () -> Stream.of(1, 2).<Integer>mapMulti((x, d) -> { d.accept(x); d.accept(x + 10); d.accept(x + 20); })
                .gather(Gatherers.mapConcurrent(1, x -> { say("f" + x); return x; })).findFirst());
        run("mapConcurrent limit2", () -> Stream.of(1, 2).<Integer>mapMulti((x, d) -> { d.accept(x); d.accept(x + 10); d.accept(x + 20); })
                .gather(Gatherers.mapConcurrent(1, x -> { say("f" + x); return x; })).limit(2).toList());
        run("int takeWhile", () -> IntStream.of(1, 2).mapMulti((x, d) -> { d.accept(x); d.accept(x + 10); d.accept(x + 2); })
                .peek(x -> say("p" + x)).takeWhile(x -> { say("t" + x); return x < 5; }).peek(x -> say("q" + x)).boxed().toList());
        run("int flatMap", () -> IntStream.of(1, 2).mapMulti((x, d) -> { d.accept(x); d.accept(x + 10); })
                .flatMap(x -> { say("f" + x); return IntStream.of(x, x).peek(y -> say("i" + y)); }).peek(x -> say("q" + x)).findFirst());
        run("long anyMatch", () -> LongStream.of(1, 2).mapMulti((x, d) -> { d.accept(x); d.accept(x + 10); }).anyMatch(x -> { say("t" + x); return true; }));
        run("double limit", () -> DoubleStream.of(1, 2).mapMulti((x, d) -> { d.accept(x); d.accept(x + 10); }).peek(x -> say("p" + x)).limit(1).peek(x -> say("q" + x)).boxed().toList());
        run("asLong asDouble findFirst", () -> IntStream.of(1, 2).mapMulti((x, d) -> { d.accept(x); d.accept(x + 10); }).asLongStream().asDoubleStream().peek(x -> say("p" + x)).findFirst());
        run("int sorted", () -> IntStream.of(2, 1).sorted().mapMulti((x, d) -> { say("m" + x); d.accept(x); d.accept(x + 10); }).findFirst());
        run("cme findFirst", () -> {
            ArrayList<Integer> l = new ArrayList<>(List.of(1, 2, 3));
            return l.stream().<Integer>mapMulti((x, d) -> { l.add(x); d.accept(x); say("m" + x); d.accept(x); say("n" + x); }).peek(x -> say("p" + x)).findFirst();
        });
        run("cme toList", () -> {
            ArrayList<Integer> l = new ArrayList<>(List.of(1, 2, 3));
            return l.stream().<Integer>mapMulti((x, d) -> { if (x == 1) l.add(9); say("m" + x); d.accept(x); }).toList();
        });
        run("sorted after all", () -> Stream.of(2, 1).<Integer>mapMulti((x, d) -> { d.accept(x); d.accept(x + 10); }).sorted().limit(2).peek(x -> say("p" + x)).toList());
        run("distinct after", () -> Stream.of(1, 1, 2).<Integer>mapMulti((x, d) -> { d.accept(x); d.accept(x); }).distinct().peek(x -> say("p" + x)).toList());
        run("other stream null", () -> other().mapMulti(null));
        run("other stream null int", () -> other().mapMultiToInt(null));
        run("other stream", () -> ((Stream<Integer>) other().<Integer>mapMulti((x, d) -> { d.accept(x); d.accept(x); })).toList());
    }

    /** A Stream that is not the library's, so mapMulti is the interface's default. */
    @SuppressWarnings("unchecked")
    static Stream<Integer> other() {
        return (Stream<Integer>) Proxy.newProxyInstance(P2.class.getClassLoader(), new Class<?>[] {Stream.class}, (p, m, a) -> {
            if (m.isDefault()) return InvocationHandler.invokeDefault(p, m, a);
            say(m.getName());
            return m.invoke(Stream.of(1, 2), a);
        });
    }
}
