import java.lang.StackWalker.Option;
import java.lang.StackWalker.StackFrame;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.Arrays;
import java.util.Iterator;
import java.util.List;
import java.util.Set;
import java.util.Spliterator;
import java.util.concurrent.Callable;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * {@code StackWalker} against the JVM. Only program frames are printed: the library is a different
 * implementation, so its own frames differ.
 */
public class StackWalking {
    static final StackWalker PLAIN = StackWalker.getInstance();
    static final StackWalker RETAIN = StackWalker.getInstance(Option.RETAIN_CLASS_REFERENCE);
    static final StackWalker DROP = StackWalker.getInstance(Option.DROP_METHOD_INFO);
    static final StackWalker BOTH = StackWalker.getInstance(
            Set.of(Option.DROP_METHOD_INFO, Option.RETAIN_CLASS_REFERENCE), 4);
    static final StackWalker REFLECT = StackWalker.getInstance(Option.SHOW_REFLECT_FRAMES);
    static final StackWalker HIDDEN = StackWalker.getInstance(Option.SHOW_HIDDEN_FRAMES);

    /** Walks while this class is initialized. */
    static final String AT_INIT = names(PLAIN);

    static class Later {
        static final String SEEN = names(PLAIN);
        static final String CALLER = caller();
    }

    static boolean own(StackFrame f) {
        return !f.getClassName().startsWith("java.");
    }

    static void dump(String label) {
        System.out.println("== " + label);
        RETAIN.forEach(f -> {
            if (own(f)) {
                System.out.println("  " + f + " | " + f.getClassName() + " " + f.getMethodName()
                        + " " + f.getDescriptor() + " " + f.getLineNumber() + " "
                        + f.getFileName() + " " + f.isNativeMethod() + " "
                        + f.toStackTraceElement() + " " + f.getDeclaringClass().getName());
            }
        });
    }

    static String names(StackWalker walker) {
        return walker.walk(s -> s.filter(StackWalking::own).map(StackFrame::getMethodName)
                .collect(Collectors.joining(",")));
    }

    static void attempt(String label, Callable<Object> body) {
        try {
            System.out.println(label + ": " + body.call());
        } catch (Throwable e) {
            System.out.println(label + ": " + e.getClass().getName() + " | " + e.getMessage());
        }
    }

    /** The exception's class only, where the JVM's message names its own internals. */
    static void refused(String label, Callable<Object> body) {
        try {
            System.out.println(label + ": " + body.call());
        } catch (Throwable e) {
            System.out.println(label + ": " + e.getClass().getName());
        }
    }

    interface Def {
        default void walkHere() {
            dump("default method");
        }

        static void staticHere() {
            Runnable r = () -> dump("lambda in an interface");
            r.run();
        }
    }

    static class Gen<T> {
        void take(T value) {
        }
    }

    static class Sub extends Gen<String> {
        @Override
        void take(String value) {
            dump("bridge");
        }
    }

    static class Built {
        Built() {
            dump("constructor");
            System.out.println("caller of a constructor's callee: " + caller());
        }
    }

    static class Initialized {
        static {
            dump("class initializer");
            System.out.println("caller from a class initializer: " + caller());
        }

        static void touch() {
        }
    }

    enum Color {
        RED;

        void walkHere() {
            dump("enum method");
        }
    }

    record Pair(int a) {
        void walkHere() {
            dump("record method");
        }
    }

    static class Boom extends RuntimeException {
    }

    static String caller() {
        return RETAIN.getCallerClass().getName();
    }

    static void target() {
        dump("method reference");
    }

    /** Small enough that the optimizer inlines the whole chain. */
    static void inlinedOuter() {
        inlinedMiddle();
    }

    static void inlinedMiddle() {
        inlinedInner();
    }

    static void inlinedInner() {
        System.out.println("inlined: " + names(PLAIN));
    }

    static void deep(int n, Runnable body) {
        if (n == 0) {
            body.run();
        } else {
            deep(n - 1, body);
        }
    }

    static StackFrame top(StackWalker walker) {
        return walker.walk(s -> s.findFirst().get());
    }

    static StackFrame pull(Iterator<StackFrame> frames) {
        return frames.next();
    }

    public static void main(String[] args) throws Exception {
        try {
            System.out.println("caller of main: " + RETAIN.getCallerClass());
        } catch (IllegalCallerException e) {
            System.out.println("caller of main: " + e.getClass().getName());
        }
        starts();
        kinds();
        threads();
        options();
        streams();
        order();
        refusals();
        callers();
        Runtime.getRuntime().addShutdownHook(new Thread(() -> {
            dump("shutdown hook");
        }));
    }

    static void starts() {
        System.out.println("field initializer: " + AT_INIT);
        System.out.println("field initializer of another class: " + Later.SEEN + " " + Later.CALLER);
        System.out.println("limited and mapped: " + limited());
        Supplier<String> lambda = () -> limited();
        System.out.println("from a lambda: " + lambda.get());
        Supplier<String> reference = StackWalking::limited;
        System.out.println("by reference: " + reference.get());
        Supplier<Class<?>> caller = RETAIN::getCallerClass;
        System.out.println("caller by reference: " + referenceCaller(caller));
    }

    static String referenceCaller(Supplier<Class<?>> caller) {
        return caller.get().getName();
    }

    static String limited() {
        return PLAIN.walk(s -> s.limit(35).map(f -> f.getClassName() + "." + f.getMethodName())
                .filter(n -> !n.startsWith("java.")).collect(Collectors.joining(",")));
    }

    static void kinds() {
        dump("main");
        Runnable lambda = () -> dump("lambda");
        lambda.run();
        Runnable reference = StackWalking::target;
        reference.run();
        new Built();
        Initialized.touch();
        Gen<String> gen = new Sub();
        gen.take("x");
        Consumer<String> bound = new Sub()::take;
        bound.accept("y");
        new Def() {
        }.walkHere();
        Def.staticHere();
        Color.RED.walkHere();
        new Pair(1).walkHere();
        Stream.of(1).map(i -> {
            dump("inside a stream");
            return i;
        }).forEach(i -> {
        });
        List.of(1, 2).forEach(i -> System.out.println("list.forEach: " + names(PLAIN)));
        inlinedOuter();
        Function<Function<Stream<StackFrame>, Long>, Long> walk = PLAIN::walk;
        System.out.println("walk by reference: "
                + walk.apply(s -> s.filter(StackWalking::own).count()));
        Consumer<Consumer<StackFrame>> each = PLAIN::forEach;
        List<String> seen = new ArrayList<>();
        each.accept(f -> seen.add(f.getMethodName() + ":" + f.getLineNumber()));
        System.out.println("forEach by reference: " + seen);
        deep(3, () -> System.out.println("recursion: " + names(PLAIN)));
    }

    static void threads() throws InterruptedException {
        Thread thread = new Thread(() -> {
            dump("thread");
            System.out.println("caller on a thread: " + caller());
        });
        thread.start();
        thread.join();
        Thread virtual = Thread.ofVirtual().start(() -> dump("virtual thread"));
        virtual.join();
        Thread bottom = new Thread() {
            @Override
            public void run() {
                dump("run override");
                try {
                    System.out.println("caller of run: " + RETAIN.getCallerClass());
                } catch (IllegalCallerException e) {
                    System.out.println("caller of run: " + e.getClass().getName());
                }
            }
        };
        bottom.start();
        bottom.join();
    }

    static void options() {
        for (Option option : new Option[] {Option.RETAIN_CLASS_REFERENCE,
                Option.DROP_METHOD_INFO, Option.SHOW_REFLECT_FRAMES, Option.SHOW_HIDDEN_FRAMES}) {
            System.out.println("option " + option + " " + option.ordinal()
                    + " " + Option.valueOf(option.name()));
        }
        System.out.println("reflect: " + names(REFLECT));
        System.out.println("options: " + Arrays.toString(Option.values()));
        // Only a chain of direct calls: the JVM adds a frame for each lambda the walk is under.
        System.out.println("hidden: " + names(HIDDEN));
        System.out.println("same default: " + (StackWalker.getInstance() == PLAIN));
        StackFrame dropped = top(DROP);
        System.out.println("dropped: [" + dropped + "] " + dropped.getClassName());
        attempt("dropped name", dropped::getMethodName);
        attempt("dropped line", dropped::getLineNumber);
        attempt("dropped file", dropped::getFileName);
        attempt("dropped native", dropped::isNativeMethod);
        attempt("dropped descriptor", dropped::getDescriptor);
        attempt("dropped element", dropped::toStackTraceElement);
        attempt("dropped class", dropped::getDeclaringClass);
        StackFrame both = top(BOTH);
        System.out.println("both: [" + both + "] "
                + (both.getDeclaringClass() == StackWalking.class));
        attempt("both descriptor", both::getDescriptor);
        attempt("both caller", () -> BOTH.getCallerClass().getSimpleName());
        StackFrame plain = top(PLAIN);
        attempt("plain class", plain::getDeclaringClass);
        attempt("plain descriptor", plain::getDescriptor);
        attempt("plain caller", PLAIN::getCallerClass);
        System.out.println("equals: " + top(PLAIN).equals(top(PLAIN)));
        var element = plain.toStackTraceElement();
        System.out.println("element: " + element.getClassLoaderName() + " "
                + element.getModuleName() + " " + element);
        attempt("depth 0", () -> StackWalker.getInstance(Set.of(), 0));
        attempt("depth first", () -> StackWalker.getInstance(null, -1));
        refused("null option", () -> StackWalker.getInstance((Option) null));
        refused("null set", () -> StackWalker.getInstance((Set<Option>) null));
        refused("null in set", () -> StackWalker.getInstance(
                new HashSet<>(Arrays.asList((Option) null))));
        refused("null set with a depth", () -> StackWalker.getInstance(null, 1));
        refused("null function", () -> PLAIN.walk(null));
        refused("null action", () -> {
            PLAIN.forEach(null);
            return 0;
        });
    }

    static void streams() {
        System.out.println("laziness: " + PLAIN.walk(s -> {
            List<String> peeked = new ArrayList<>();
            var found = s.peek(f -> peeked.add(f.getMethodName()))
                    .filter(f -> f.getMethodName().equals("streams")).findFirst().isPresent();
            return peeked + " " + found;
        }));
        System.out.println("characteristics: "
                + PLAIN.walk(s -> s.spliterator().characteristics()));
        System.out.println("estimate: " + PLAIN.walk(s -> s.spliterator().estimateSize()));
        System.out.println("split: " + PLAIN.walk(s -> s.spliterator().trySplit()));
        System.out.println("parallel: " + PLAIN.walk(s -> s.parallel().filter(StackWalking::own)
                .map(StackFrame::getMethodName).collect(Collectors.toList())));
        System.out.println("null result: " + PLAIN.walk(s -> null));
        deep(100, () -> System.out.println("deep: "
                + PLAIN.walk(s -> s.filter(StackWalking::own).count())));
        deep(3000, () -> System.out.println("past the trace limit: "
                + PLAIN.walk(s -> s.filter(StackWalking::own).count())));
        // The frames are read while the stack above the walk grows and shrinks.
        deep(40, () -> System.out.println("pulled from deeper: " + PLAIN.walk(s -> {
            Iterator<StackFrame> frames = s.filter(StackWalking::own).iterator();
            int[] count = {0};
            while (frames.hasNext()) {
                int depth = count[0] % 7;
                deep(depth, () -> {
                    pull(frames);
                    count[0]++;
                });
            }
            return count[0];
        })));
    }

    /** Which of the walk's state, a null argument and the end of the stack is reported. */
    static void order() {
        deep(20, () -> PLAIN.walk(s -> {
            Spliterator<StackFrame> frames = s.spliterator();
            refused("fresh, null action", () -> frames.tryAdvance(null));
            refused("fresh, null for the rest", () -> {
                frames.forEachRemaining(null);
                return 0;
            });
            int[] rest = {0};
            frames.forEachRemaining(f -> rest[0]++);
            System.out.println("left after two failures: " + rest[0]);
            refused("exhausted, null action", () -> frames.tryAdvance(null));
            refused("exhausted, null for the rest", () -> {
                frames.forEachRemaining(null);
                return "returned";
            });
            onThread(() -> attemptAdvance("on another thread", frames));
            return null;
        }));
        deep(20, () -> {
            Spliterator<StackFrame> frames = PLAIN.walk(Stream::spliterator);
            attemptAdvance("after the walk", frames);
            refused("after the walk, null for the rest", () -> {
                frames.forEachRemaining(null);
                return 0;
            });
        });
        PLAIN.walk(s -> {
            refused("in the walk, forEach(null)", () -> {
                s.forEach(null);
                return 0;
            });
            return null;
        });
    }

    static void attemptAdvance(String label, Spliterator<StackFrame> frames) {
        refused(label + ", null action", () -> frames.tryAdvance(null));
        refused(label + ", an action", () -> frames.tryAdvance(f -> {
        }));
    }

    static void onThread(Runnable body) {
        Thread thread = new Thread(body);
        thread.start();
        try {
            thread.join();
        } catch (InterruptedException e) {
            throw new AssertionError(e);
        }
    }

    static void refusals() {
        List<Stream<StackFrame>> kept = new ArrayList<>();
        PLAIN.walk(s -> kept.add(s));
        attempt("after the walk", () -> kept.get(0).count());
        List<Spliterator<StackFrame>> split = new ArrayList<>();
        PLAIN.walk(s -> split.add(s.spliterator()));
        attempt("spliterator after", () -> split.get(0).tryAdvance(f -> {
        }));
        attempt("rest after", () -> {
            split.get(0).forEachRemaining(f -> {
            });
            return 0;
        });
        attempt("split after", () -> split.get(0).trySplit());
        attempt("estimate after", () -> split.get(0).estimateSize());
        attempt("twice", () -> PLAIN.walk(s -> {
            s.count();
            return s.count();
        }));
        attempt("closed by the function", () -> PLAIN.walk(s -> {
            s.close();
            return s.count();
        }));
        attempt("another thread", () -> PLAIN.walk(s -> {
            String[] out = new String[1];
            Thread other = new Thread(() -> {
                try {
                    out[0] = "" + s.count();
                } catch (IllegalStateException e) {
                    out[0] = e.getMessage();
                }
            }, "other");
            other.start();
            try {
                other.join();
            } catch (InterruptedException e) {
                throw new AssertionError(e);
            }
            return out[0];
        }));
        attempt("function throws", () -> PLAIN.walk(s -> {
            kept.add(s);
            throw new Boom();
        }));
        attempt("after a throw", () -> kept.get(1).count());
        System.out.println("walk after a throw: " + names(PLAIN));
        System.out.println("nested: " + PLAIN.walk(s -> {
            Iterator<StackFrame> frames = s.filter(StackWalking::own).iterator();
            StringBuilder outer = new StringBuilder(frames.next().getMethodName());
            String inner = names(PLAIN);
            while (frames.hasNext()) {
                outer.append(',').append(frames.next().getMethodName());
            }
            return inner + " / " + outer;
        }));
        switching(false);
        switching(true);
    }

    /** Another thread runs, and walks its own stack, between two batches of one walk. */
    static void switching(boolean virtual) {
        Runnable walker = () -> deep(40, () -> System.out.println("switched: " + PLAIN.walk(s -> {
            Iterator<StackFrame> frames = s.filter(StackWalking::own).iterator();
            frames.next();
            int count = 1;
            Thread other = new Thread(() -> deep(60, () -> System.out.println("meanwhile: "
                    + PLAIN.walk(t -> t.filter(StackWalking::own).count()))));
            other.start();
            try {
                other.join();
            } catch (InterruptedException e) {
                throw new AssertionError(e);
            }
            Thread.yield();
            while (frames.hasNext()) {
                frames.next();
                count++;
            }
            return count;
        })));
        Thread thread = virtual ? Thread.ofVirtual().unstarted(walker) : new Thread(walker);
        thread.start();
        try {
            thread.join();
        } catch (InterruptedException e) {
            throw new AssertionError(e);
        }
    }

    static void callers() {
        refused("caller of a helper's caller", RETAIN::getCallerClass);
        System.out.println("caller: " + caller());
        Supplier<String> reference = StackWalking::caller;
        System.out.println("caller through a reference: " + reference.get());
        Inner.go();
        Initialized.touch();
    }

    static class Inner {
        static void go() {
            System.out.println("caller of go's callee: " + Callee.who());
        }
    }

    static class Callee {
        static String who() {
            return RETAIN.getCallerClass().getName();
        }
    }
}
