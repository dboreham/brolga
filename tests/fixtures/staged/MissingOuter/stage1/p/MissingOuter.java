package p;

/**
 * Nesting questions about classes whose outer class the test takes away, or makes unloadable,
 * after they are compiled. {@code Out$1L} and its like name the local and anonymous classes of
 * the second stage, which replaces the stubs of this one.
 */
public class MissingOuter {
    interface Question {
        Object ask();
    }

    static void show(String label, Question question) {
        try {
            System.out.println(label + ": " + question.ask());
        } catch (LinkageError e) {
            System.out.println(label + ": " + e.getClass().getName() + " / " + e.getMessage()
                    + " / " + e.getCause());
        }
    }

    static void all(String n, Class<?> c) {
        show(n + " enclosing", () -> c.getEnclosingClass());
        show(n + " declaring", () -> c.getDeclaringClass());
        show(n + " member", () -> c.isMemberClass());
        show(n + " local", () -> c.isLocalClass());
        show(n + " anonymous", () -> c.isAnonymousClass());
        show(n + " simple", () -> c.getSimpleName());
        show(n + " canonical", () -> c.getCanonicalName());
        show(n + " type", () -> c.getTypeName());
        show(n + " package", () -> c.getPackageName());
        show(n + " modifiers", () -> c.getModifiers());
    }

    public static void main(String[] args) {
        all("member", Out.Inner.class);
        all("array", Out.Inner[][].class);
        all("deeper", Out.Inner.Deeper.class);
        all("local", Out$1L.class);
        all("anonymous", Out$1.class);
        all("member of local", Out$1L$In.class);
        all("local of member", Out$Inner$1L.class);
    }
}
