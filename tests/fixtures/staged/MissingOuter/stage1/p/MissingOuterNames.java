package p;

/** As {@code MissingOuter}, in a program that asks for names and nothing else. */
public class MissingOuterNames {
    static void show(String label, Class<?> c, boolean canonical) {
        try {
            System.out.println(label + ": " + (canonical ? c.getCanonicalName() : c.getSimpleName()));
        } catch (NoClassDefFoundError e) {
            System.out.println(label + ": " + e.getMessage());
        } catch (IncompatibleClassChangeError e) {
            System.out.println(label + ": " + e.getMessage());
        }
    }

    public static void main(String[] args) {
        Class<?>[] classes = {Out.Inner.class, Out.Inner[].class, Out.Inner.Deeper.class,
                Out$1L.class, Out$1.class, Out$1L$In.class, Out$Inner$1L.class, String.class};
        for (Class<?> c : classes) {
            show("simple", c, false);
            show("canonical", c, true);
        }
    }
}
