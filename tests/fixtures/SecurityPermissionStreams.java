import java.security.Permission;
import java.security.PermissionCollection;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.Enumeration;
import java.util.Iterator;
import java.util.List;
import java.util.Spliterator;
import java.util.Vector;
import java.util.function.Consumer;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/** PermissionCollection.elementsAsStream: when the subclass is asked, and every way to consume it. */
public class SecurityPermissionStreams {
    static final class Perm extends Permission {
        Perm(String name) {
            super(name);
        }

        @Override
        public boolean implies(Permission permission) {
            return false;
        }

        @Override
        public boolean equals(Object other) {
            return other instanceof Perm perm && getName().equals(perm.getName());
        }

        @Override
        public int hashCode() {
            return getName().hashCode();
        }

        @Override
        public String getActions() {
            return "";
        }
    }

    /** Where a source fails: in the call of this name. */
    static String failing = "";
    static Throwable failure;
    static boolean logged;

    static void call(String name) {
        if (logged) {
            System.out.println("  " + name);
        }
        if (failing.equals(name)) {
            SecurityPermissionStreams.<RuntimeException>raise(failure);
        }
    }

    @SuppressWarnings("unchecked")
    static <T extends Throwable> void raise(Throwable thrown) throws T {
        throw (T) thrown;
    }

    static class Plain implements Enumeration<Permission> {
        private final Enumeration<Permission> from;

        Plain(Enumeration<Permission> from) {
            this.from = from;
        }

        @Override
        public boolean hasMoreElements() {
            call("hasMoreElements");
            return from.hasMoreElements();
        }

        @Override
        public Permission nextElement() {
            call("nextElement");
            return from.nextElement();
        }
    }

    /** An enumeration with an iterator of its own, which has a forEachRemaining of its own. */
    static final class Own extends Plain {
        private final Iterator<Permission> items;

        Own(List<Permission> items) {
            super(Collections.emptyEnumeration());
            this.items = items.iterator();
        }

        @Override
        public Iterator<Permission> asIterator() {
            call("asIterator");
            return new Iterator<Permission>() {
                @Override
                public boolean hasNext() {
                    call("hasNext");
                    return items.hasNext();
                }

                @Override
                public Permission next() {
                    call("next");
                    return items.next();
                }

                @Override
                public void forEachRemaining(Consumer<? super Permission> action) {
                    call("forEachRemaining");
                    while (items.hasNext()) {
                        action.accept(items.next());
                    }
                }
            };
        }
    }

    static class Held extends PermissionCollection {
        Enumeration<Permission> source;
        boolean claimed;

        Held(Enumeration<Permission> source) {
            this.source = source;
        }

        @Override
        public void add(Permission permission) {}

        @Override
        public boolean implies(Permission permission) {
            return false;
        }

        @Override
        public Enumeration<Permission> elements() {
            call("elements");
            return source;
        }

        @Override
        public boolean isReadOnly() {
            call("isReadOnly");
            return claimed || super.isReadOnly();
        }
    }

    static List<Permission> perms(String... names) {
        List<Permission> list = new ArrayList<>();
        for (String name : names) {
            list.add(name == null ? null : new Perm(name));
        }
        return list;
    }

    static Held plain(String... names) {
        return new Held(new Plain(Collections.enumeration(perms(names))));
    }

    static Held own(String... names) {
        return new Held(new Own(perms(names)));
    }

    static Held numbered(int count) {
        List<Permission> list = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            list.add(new Perm("p" + i));
        }
        return new Held(Collections.enumeration(list));
    }

    static String name(Permission permission) {
        return permission == null ? "null" : permission.getName();
    }

    static void print(Permission permission) {
        System.out.println(name(permission));
    }

    interface Body {
        void run();
    }

    static void attempt(String label, Body body) {
        System.out.println("-- " + label);
        try {
            body.run();
        } catch (NullPointerException e) {
            System.out.println("null pointer");
        } catch (Throwable thrown) {
            // The messages of the library's own exceptions are not compared.
            System.out.println(thrown.getClass().getName() + (thrown == failure ? " " + thrown.getMessage() : ""));
        }
    }

    interface Consume {
        void of(Stream<Permission> stream);
    }

    static final String[] NAMES = {
        "forEach", "forEachOrdered", "toList", "collect", "toArray", "count", "findFirst", "findAny",
        "anyMatch", "allMatch", "noneMatch", "limit", "skip", "takeWhile", "dropWhile", "sorted",
        "distinct", "flatMap", "mapMulti", "reduce", "max", "iterator", "tryAdvance", "forEachRemaining",
        "concat", "parallel", "onClose",
    };

    static void consume(String how, Stream<Permission> stream) {
        Comparator<Permission> byName = Comparator.comparing(SecurityPermissionStreams::name);
        switch (how) {
            case "forEach" -> stream.forEach(SecurityPermissionStreams::print);
            case "forEachOrdered" -> stream.forEachOrdered(SecurityPermissionStreams::print);
            case "toList" -> System.out.println(stream.map(SecurityPermissionStreams::name).toList());
            case "collect" -> System.out.println(
                    stream.map(SecurityPermissionStreams::name).collect(Collectors.joining(",")));
            case "toArray" -> System.out.println(stream.toArray().length);
            case "count" -> System.out.println(stream.count());
            case "findFirst" -> System.out.println(stream.findFirst().map(SecurityPermissionStreams::name));
            case "findAny" -> System.out.println(stream.findAny().map(SecurityPermissionStreams::name));
            case "anyMatch" -> System.out.println(stream.anyMatch(p -> name(p).equals("b")));
            case "allMatch" -> System.out.println(stream.allMatch(p -> name(p).equals("a")));
            case "noneMatch" -> System.out.println(stream.noneMatch(p -> name(p).equals("b")));
            case "limit" -> stream.limit(2).forEach(SecurityPermissionStreams::print);
            case "skip" -> stream.skip(1).forEach(SecurityPermissionStreams::print);
            case "takeWhile" -> stream.takeWhile(p -> !name(p).equals("b")).forEach(SecurityPermissionStreams::print);
            case "dropWhile" -> stream.dropWhile(p -> !name(p).equals("b")).forEach(SecurityPermissionStreams::print);
            case "sorted" -> stream.sorted(byName).forEach(SecurityPermissionStreams::print);
            case "distinct" -> stream.distinct().forEach(SecurityPermissionStreams::print);
            case "flatMap" -> stream.flatMap(p -> Stream.of(p, p)).forEach(SecurityPermissionStreams::print);
            case "mapMulti" -> stream.<String>mapMulti((p, sink) -> sink.accept(name(p)))
                    .forEach(System.out::println);
            case "reduce" -> System.out.println(stream.map(SecurityPermissionStreams::name).reduce("", String::concat));
            case "max" -> System.out.println(stream.max(byName).map(SecurityPermissionStreams::name));
            case "iterator" -> {
                Iterator<Permission> each = stream.iterator();
                System.out.println("made");
                while (each.hasNext()) {
                    print(each.next());
                }
                // The JVM asks the source again here; this library's stream iterator does not.
                logged = false;
                System.out.println(each.hasNext());
                logged = true;
            }
            case "tryAdvance" -> {
                Spliterator<Permission> each = stream.spliterator();
                for (int i = 0; i < 5; i++) {
                    System.out.println(each.tryAdvance(SecurityPermissionStreams::print));
                }
            }
            case "forEachRemaining" -> {
                Spliterator<Permission> each = stream.spliterator();
                each.tryAdvance(SecurityPermissionStreams::print);
                each.forEachRemaining(SecurityPermissionStreams::print);
                each.forEachRemaining(SecurityPermissionStreams::print);
            }
            case "concat" -> Stream.concat(stream, Stream.of((Permission) null))
                    .forEach(SecurityPermissionStreams::print);
            case "parallel" -> {
                // The JVM splits the source; a parallel stream here runs sequentially.
                logged = false;
                var parallel = stream.parallel();
                System.out.println(parallel.isParallel());
                System.out.println(parallel.map(SecurityPermissionStreams::name).toList());
                logged = true;
            }
            case "onClose" -> {
                try (var closing = stream.onClose(() -> System.out.println("closed"))) {
                    System.out.println(closing.count());
                }
            }
            default -> throw new AssertionError(how);
        }
    }

    static void consumption() {
        logged = true;
        for (String how : NAMES) {
            attempt("plain " + how, () -> consume(how, plain("b", "a", "b").elementsAsStream()));
            attempt("own " + how, () -> consume(how, own("b", "a", "b").elementsAsStream()));
            attempt("empty " + how, () -> consume(how, plain().elementsAsStream()));
            attempt("null element " + how, () -> consume(how, plain("a", null, "b").elementsAsStream()));
        }
        attempt("used twice", () -> {
            var stream = plain("a").elementsAsStream();
            stream.count();
            stream.count();
        });
    }

    static void traits() {
        logged = true;
        attempt("open", () -> shape(plain("a")));
        attempt("set read only", () -> {
            Held held = plain("a");
            held.setReadOnly();
            shape(held);
        });
        attempt("claimed read only", () -> {
            Held held = own("a");
            held.claimed = true;
            shape(held);
        });
        attempt("read only after the stream", () -> {
            Held held = plain("a");
            var stream = held.elementsAsStream();
            held.setReadOnly();
            System.out.println(stream.spliterator().characteristics());
        });
    }

    static void shape(Held held) {
        Spliterator<Permission> each = held.elementsAsStream().spliterator();
        System.out.println(each.characteristics() + " " + each.estimateSize() + " " + each.getExactSizeIfKnown());
        attempt("comparator", () -> System.out.println(each.getComparator()));
    }

    static void splits() {
        logged = false;
        for (int count : new int[] {0, 1, 2, 1024, 1025, 5000}) {
            attempt("split " + count, () -> {
                Spliterator<Permission> rest = numbered(count).elementsAsStream().spliterator();
                for (int i = 0; i < 6; i++) {
                    Spliterator<Permission> part = rest.trySplit();
                    if (part == null) {
                        System.out.println("no part " + rest.estimateSize());
                        break;
                    }
                    int[] seen = {0};
                    System.out.println(part.characteristics() + " " + part.estimateSize() + " "
                            + rest.characteristics() + " " + rest.estimateSize());
                    part.forEachRemaining(p -> seen[0]++);
                    System.out.println("held " + seen[0]);
                }
            });
        }
        logged = true;
        attempt("split calls", () -> {
            Spliterator<Permission> rest = own("a", "b").elementsAsStream().spliterator();
            Spliterator<Permission> part = rest.trySplit();
            part.forEachRemaining(SecurityPermissionStreams::print);
            System.out.println(rest.trySplit());
        });
    }

    static void nulls() {
        logged = true;
        attempt("tryAdvance null", () -> own("a").elementsAsStream().spliterator().tryAdvance(null));
        attempt("forEachRemaining null", () -> own("a").elementsAsStream().spliterator().forEachRemaining(null));
        attempt("no enumeration", () -> new Held(null).elementsAsStream());
        attempt("no iterator", () -> new Held(new Plain(Collections.emptyEnumeration()) {
            @Override
            public Iterator<Permission> asIterator() {
                call("asIterator");
                return null;
            }
        }).elementsAsStream());
    }

    static void failures() {
        logged = true;
        Throwable[] thrown = {
            new IllegalStateException("state"),
            new java.util.NoSuchElementException("gone"),
            new AssertionError("error"),
            new java.io.IOException("checked"),
        };
        String[] calls = {
            "isReadOnly", "elements", "asIterator", "hasNext", "next", "forEachRemaining",
            "hasMoreElements", "nextElement",
        };
        for (Throwable each : thrown) {
            for (String where : calls) {
                boolean plainCall = where.endsWith("Element") || where.endsWith("Elements");
                failure = each;
                failing = where;
                String label = where + " throws " + each.getClass().getSimpleName();
                attempt(label, () -> {
                    var stream = (plainCall ? plain("a", "b") : own("a", "b")).elementsAsStream();
                    System.out.println("made");
                    if (where.equals("hasNext") || where.equals("next")) {
                        System.out.println(stream.findFirst().map(SecurityPermissionStreams::name));
                    } else {
                        stream.forEach(SecurityPermissionStreams::print);
                    }
                });
                failing = "";
                failure = null;
            }
        }
    }

    /** A subclass may give a stream of its own. */
    static final class Replaced extends Held {
        Replaced() {
            super(null);
        }

        @Override
        public Stream<Permission> elementsAsStream() {
            return Stream.of(new Perm("replaced"));
        }
    }

    static void changes() {
        logged = false;
        attempt("live enumeration", () -> {
            Vector<Permission> held = new Vector<>(perms("a"));
            var stream = new Held(held.elements()).elementsAsStream();
            held.add(new Perm("later"));
            System.out.println(stream.map(SecurityPermissionStreams::name).toList());
        });
        attempt("changed during", () -> {
            List<Permission> held = perms("a", "b");
            new Held(Collections.enumeration(held)).elementsAsStream().forEach(p -> held.add(new Perm("c")));
        });
        attempt("same enumeration twice", () -> {
            Held held = plain("a", "b");
            var first = held.elementsAsStream();
            var second = held.elementsAsStream();
            System.out.println(first.count() + " " + second.count());
        });
        attempt("list elements", () -> {
            var stream = new Held(Collections.enumeration(Arrays.asList(new Perm("x"), new Perm("x"))));
            System.out.println(stream.elementsAsStream().distinct().count());
        });
        attempt("own stream", () -> {
            PermissionCollection held = new Replaced();
            System.out.println(held.elementsAsStream().map(SecurityPermissionStreams::name).toList());
        });
    }

    public static void main(String[] args) {
        traits();
        consumption();
        splits();
        nulls();
        failures();
        changes();
    }
}
