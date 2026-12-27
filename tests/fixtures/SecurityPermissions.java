import java.io.Serializable;
import java.security.AccessControlException;
import java.security.Guard;
import java.security.Permission;
import java.security.PermissionCollection;
import java.util.Collections;
import java.util.Enumeration;
import java.util.InputMismatchException;
import java.util.NoSuchElementException;
import java.util.ConcurrentModificationException;
import java.util.List;
import java.util.ArrayList;
import java.util.Spliterator;

@SuppressWarnings("removal")
public class SecurityPermissions {
    static class Named extends Permission {
        private final String actions;
        int reads;

        Named(String name, String actions) {
            super(name);
            this.actions = actions;
        }

        @Override
        public boolean implies(Permission permission) {
            return equals(permission);
        }

        @Override
        public boolean equals(Object other) {
            return other instanceof Named named && String.valueOf(getName()).equals(named.getName());
        }

        @Override
        public int hashCode() {
            return String.valueOf(getName()).hashCode();
        }

        @Override
        public String getActions() {
            reads++;
            return actions;
        }
    }

    static class Listed extends PermissionCollection {
        private final List<Permission> held = new ArrayList<>();

        @Override
        public void add(Permission permission) {
            if (isReadOnly()) {
                throw new SecurityException("read only");
            }
            held.add(permission);
        }

        @Override
        public boolean implies(Permission permission) {
            return held.stream().anyMatch(p -> p.implies(permission));
        }

        @Override
        public Enumeration<Permission> elements() {
            System.out.println("elements");
            return Collections.enumeration(held);
        }

        @Override
        public int hashCode() {
            return 0xbeef;
        }
    }

    static class Claimed extends Listed {
        @Override
        public boolean isReadOnly() {
            System.out.println("isReadOnly");
            return true;
        }
    }

    /** A permission whose text is null, empty or an exception. */
    static class Spoken extends Named {
        private final String text;
        private final RuntimeException failure;

        Spoken(String text, RuntimeException failure) {
            super("spoken", null);
            this.text = text;
            this.failure = failure;
        }

        @Override
        public String toString() {
            System.out.println("toString");
            if (failure != null) {
                throw failure;
            }
            return text;
        }
    }

    /** Three steps, one of which may fail. Every call is printed. */
    static class Stepped implements Enumeration<Permission> {
        private final int failingNext;
        private final int failingHas;
        private final RuntimeException failure;
        private int step;

        Stepped(int failingNext, int failingHas, RuntimeException failure) {
            this.failingNext = failingNext;
            this.failingHas = failingHas;
            this.failure = failure;
        }

        @Override
        public boolean hasMoreElements() {
            System.out.println("has");
            if (step == failingHas) {
                throw failure;
            }
            return step < 3;
        }

        @Override
        public Permission nextElement() {
            System.out.println("next");
            if (++step == failingNext) {
                throw failure;
            }
            return new Named("step" + step, null);
        }
    }

    interface Elements {
        Enumeration<Permission> get();
    }

    static void walk(String label, Elements elements) {
        PermissionCollection collection = new Listed() {
            @Override
            public Enumeration<Permission> elements() {
                System.out.println("elements");
                return elements.get();
            }

            @Override
            public int hashCode() {
                System.out.println("hashCode");
                return 0x12;
            }
        };
        System.out.println("-- " + label);
        try {
            String text = collection.toString();
            System.out.println(text.substring(text.indexOf('@')).replace("\n", "|"));
        } catch (NullPointerException e) {
            System.out.println("toString: null pointer");
        } catch (RuntimeException | AssertionError e) {
            System.out.println("toString: " + e.getClass().getName() + " " + e.getMessage());
        }
        try {
            var stream = collection.elementsAsStream();
            System.out.println("made");
            System.out.println(stream.map(p -> p == null ? "null" : "one").toList());
        } catch (NullPointerException e) {
            System.out.println("stream: null pointer");
        } catch (RuntimeException | AssertionError e) {
            System.out.println("stream: " + e.getClass().getName() + " " + e.getMessage());
        }
    }

    static void walks() {
        Permission ok = new Named("ok", null);
        walk("empty", Collections::emptyEnumeration);
        walk("no enumeration", () -> null);
        walk("elements throws NoSuchElementException", () -> {
            throw new NoSuchElementException("early");
        });
        walk("elements throws IllegalStateException", () -> {
            throw new IllegalStateException("early");
        });
        walk("null element", () -> Collections.enumeration(java.util.Arrays.asList(ok, null, ok)));
        walk("null text", () -> Collections.enumeration(List.of(new Spoken(null, null), ok)));
        walk("empty text", () -> Collections.enumeration(List.of(new Spoken("", null), ok)));
        walk("text throws NoSuchElementException", () -> Collections.enumeration(
                List.of(ok, new Spoken(null, new NoSuchElementException("text")), ok)));
        walk("text throws IllegalStateException", () -> Collections.enumeration(
                List.of(ok, new Spoken(null, new IllegalStateException("text")), ok)));
        RuntimeException[] failures = {
            new NoSuchElementException("gone"),
            new InputMismatchException("subclass"),
            new ConcurrentModificationException("changed"),
            new IllegalStateException("state"),
            new NullPointerException("pointer"),
        };
        for (RuntimeException failure : failures) {
            String name = failure.getClass().getSimpleName();
            walk("second next throws " + name, () -> new Stepped(2, -1, failure));
            walk("last next throws " + name, () -> new Stepped(3, -1, failure));
            walk("first has throws " + name, () -> new Stepped(-1, 0, failure));
            walk("second has throws " + name, () -> new Stepped(-1, 1, failure));
        }
        walk("next throws Error", () -> new Enumeration<Permission>() {
            @Override
            public boolean hasMoreElements() {
                return true;
            }

            @Override
            public Permission nextElement() {
                throw new AssertionError("error");
            }
        });
        Listed late = new Listed();
        var stream = late.elementsAsStream();
        late.setReadOnly();
        System.out.println(stream.spliterator().characteristics());
    }

    static void guard(Guard guard, Object object) {
        try {
            guard.checkGuard(object);
            System.out.println("allowed");
        } catch (SecurityException e) {
            System.out.println(e.getClass().getName() + ": " + e.getMessage());
        }
    }

    public static void main(String[] args) {
        Named read = new Named("file", "read");
        System.out.println(read);
        System.out.println(read.reads);
        System.out.println(new Named("empty", ""));
        System.out.println(new Named("blank", "  "));
        System.out.println(new Named("none", null));
        System.out.println(new Named(null, null));
        System.out.println(new Named(null, null).getName());
        System.out.println(new Permission("anonymous") {
            @Override
            public boolean implies(Permission permission) {
                return false;
            }

            @Override
            public boolean equals(Object other) {
                return this == other;
            }

            @Override
            public int hashCode() {
                return 1;
            }

            @Override
            public String getActions() {
                return "a,b";
            }
        });
        System.out.println(read.newPermissionCollection());
        Object erased = read;
        System.out.println((erased instanceof Guard) + " " + (erased instanceof Serializable));
        guard(read, new Object());
        guard(new Named(null, null), null);

        AccessControlException plain = new AccessControlException("denied");
        System.out.println(plain);
        System.out.println(plain.getPermission() + " " + plain.getCause());
        AccessControlException with = new AccessControlException("denied", read);
        System.out.println(with.getPermission() == read);
        System.out.println(new AccessControlException(null, null));
        plain.initCause(new IllegalStateException("later"));
        System.out.println(plain.getCause().getMessage());
        try {
            throw with;
        } catch (SecurityException e) {
            System.out.println("caught " + e.getMessage());
        }

        Listed listed = new Listed();
        System.out.print(listed);
        System.out.println(listed.isReadOnly());
        listed.add(read);
        listed.add(new Named("other", null));
        System.out.print(listed);
        System.out.println(listed.implies(new Named("file", null)));
        Spliterator<Permission> open = listed.elementsAsStream().spliterator();
        System.out.println(open.characteristics() + " " + open.estimateSize());
        var late = listed.elementsAsStream();
        listed.add(new Named("late", null));
        // The stream took its enumeration when it was made, before the list changed.
        try {
            System.out.println(late.map(Permission::getName).toList());
        } catch (ConcurrentModificationException e) {
            System.out.println("changed since");
        }
        listed.setReadOnly();
        listed.setReadOnly();
        System.out.println(listed.isReadOnly() + " " + listed.elementsAsStream().isParallel());
        System.out.println(listed.elementsAsStream().spliterator().characteristics());
        try {
            listed.add(read);
        } catch (SecurityException e) {
            System.out.println(e.getMessage());
        }
        System.out.println(new Claimed().elementsAsStream().spliterator().characteristics());
        Listed holes = new Listed();
        holes.add(null);
        try {
            holes.toString();
        } catch (NullPointerException e) {
            System.out.println("null element");
        }
        walks();
    }
}
