import java.util.*;

/**
 * {@code ResourceBundle.Control.newBundle} called by the program, with names built at run time.
 * The test adds the properties files.
 */
public class BundleDirect {
    public static class Msg extends ListResourceBundle {
        @Override
        protected Object[][] getContents() {
            return new Object[][] {{"k", getClass().getSimpleName()}};
        }
    }

    public static class Msg_fr extends Msg {}

    public static class Msg_iw extends Msg {}

    public static class Other extends Msg {}

    /** Named by no constant of the program: the run builds the name. */
    public static class Hidden extends Msg {}

    public static class Plain {
        static {
            System.out.println("Plain initialized");
        }
    }

    public interface Shape {}

    public enum Letter { A }

    public record Pair() {}

    public abstract static class Abstract extends Msg {
        static {
            System.out.println("Abstract initialized");
        }
    }

    public abstract static class AbstractPrivate extends Msg {
        private AbstractPrivate() {}
    }

    public static class NoConstructor extends Msg {
        static {
            System.out.println("NoConstructor initialized");
        }

        public NoConstructor(int x) {}
    }

    public class Inner extends Msg {}

    public static class PrivateConstructor extends Msg {
        static {
            System.out.println("PrivateConstructor initialized");
        }

        private PrivateConstructor() {}
    }

    public static class ProtectedConstructor extends Msg {
        protected ProtectedConstructor() {}
    }

    static class PackageClass extends Msg {
        public PackageClass() {}
    }

    public static class Throws extends Msg {
        public Throws() {
            throw new IllegalStateException("constructor");
        }
    }

    public static class Fails extends Msg {
        static final int VALUE = 1 / zero();

        static int zero() {
            return 0;
        }
    }

    /** Looks its bundles up under another base name. */
    static class Renaming extends ResourceBundle.Control {
        @Override
        public ResourceBundle newBundle(String baseName, Locale locale, String format,
                ClassLoader loader, boolean reload)
                throws IllegalAccessException, InstantiationException, java.io.IOException {
            String other = baseName.equals("alias") ? "BundleDirect$Other" : baseName;
            return super.newBundle(other, locale, format, loader, reload);
        }
    }

    /** Passes on the name it is given. */
    static class Passing extends ResourceBundle.Control {
        @Override
        public ResourceBundle newBundle(String baseName, Locale locale, String format,
                ClassLoader loader, boolean reload)
                throws IllegalAccessException, InstantiationException, java.io.IOException {
            return super.newBundle(baseName, locale, format, loader, reload);
        }
    }

    static class NullName extends ResourceBundle.Control {
        @Override
        public String toBundleName(String baseName, Locale locale) {
            return null;
        }
    }

    private static final ClassLoader LOADER = BundleDirect.class.getClassLoader();
    private static final ResourceBundle.Control CONTROL = new ResourceBundle.Control() {};

    interface Call {
        ResourceBundle run() throws Exception;
    }

    static void show(String label, Call call) {
        try {
            ResourceBundle bundle = call.run();
            if (bundle == null) {
                System.out.println(label + ": null");
                return;
            }
            System.out.println(label + ": " + bundle.getClass().getName() + " "
                    + new TreeSet<>(bundle.keySet()) + " " + bundle.getBaseBundleName() + " "
                    + bundle.getLocale());
        } catch (Throwable e) {
            Throwable cause = e.getCause();
            System.out.println(label + ": " + e.getClass().getName()
                    + (e instanceof ClassCastException ? " " + e.getMessage() : "")
                    + (cause == null ? "" : " / " + cause.getClass().getName()));
        }
    }

    static void load(String label, ResourceBundle.Control control, String base, Locale locale,
            String format, ClassLoader loader) {
        show(label, () -> control.newBundle(base, locale, format, loader, false));
    }

    /** A properties bundle is embedded for the constant name at its call. */
    static void properties() {
        show("direct", () -> CONTROL.newBundle(
                "direct", Locale.ROOT, "java.properties", LOADER, false));
        show("direct fr", () -> CONTROL.newBundle(
                "direct", Locale.FRENCH, "java.properties", LOADER, false));
        show("direct de", () -> CONTROL.newBundle(
                "direct", Locale.GERMAN, "java.properties", LOADER, false));
        show("direct id", () -> CONTROL.newBundle(
                "direct", Locale.of("id"), "java.properties", LOADER, false));
        show("broken", () -> CONTROL.newBundle(
                "broken", Locale.ROOT, "java.properties", LOADER, false));
        show("passed on", () -> new Passing().newBundle(
                "passed", Locale.ROOT, "java.properties", LOADER, false));
    }

    static void load(String base, Locale locale, String format) {
        load(base + " " + locale + " " + format, CONTROL, base, locale, format, LOADER);
    }

    public static void main(String[] args) {
        String own = BundleDirect.class.getName() + "$";
        direct(own);
        ResourceBundle found = ResourceBundle.getBundle("BundleDirect$Msg", Locale.ROOT, CONTROL);
        System.out.println("getBundle: " + found.getString("k"));
        direct(own);

        load("alias", new Renaming(), "alias", Locale.ROOT, "java.class", LOADER);
        properties();
        System.out.println("renamed: " + ResourceBundle
                .getBundle("BundleDirect$Msg", Locale.ROOT, new Renaming()).getString("k"));
        // A run-time name finds its class in a program that calls newBundle.
        System.out.println("built: " + ResourceBundle
                .getBundle(own + "Hidden".trim(), Locale.ROOT, CONTROL).getString("k"));
        for (String bad : new String[] {"Plain", "Abstract", "NoConstructor", "Throws"}) {
            try {
                ResourceBundle.getBundle(own + bad, Locale.ROOT,
                        ResourceBundle.Control.getNoFallbackControl(
                                ResourceBundle.Control.FORMAT_CLASS));
                System.out.println("found " + bad);
            } catch (MissingResourceException e) {
                Throwable cause = e.getCause();
                System.out.println("missing " + bad + ": "
                        + (cause == null ? null : cause.getClass().getName()));
            }
        }
    }

    static void direct(String own) {
        load("BundleDirect$Msg", Locale.ROOT, "java.class");
        load("BundleDirect$Msg", Locale.FRENCH, "java.class");
        load("BundleDirect$Msg", Locale.GERMAN, "java.class");
        load("BundleDirect$Msg", Locale.of("he"), "java.class");
        String[] names = {
            "Hidden", "Missing", "Plain", "Shape", "Letter", "Pair", "Abstract",
            "AbstractPrivate", "NoConstructor", "Inner", "PrivateConstructor",
            "ProtectedConstructor", "PackageClass", "Throws", "Fails", "Fails",
        };
        for (String name : names) {
            load(own + name, Locale.ROOT, "java.class");
        }
        load("java/lang/Object", Locale.ROOT, "java.class");
        load("", Locale.ROOT, "java.class");
        load(own + "Plain\nc", Locale.ROOT, "java.class");

        load("BundleDirect$Msg", Locale.ROOT, "java.xml");

        nulls("null base", null, Locale.ROOT, "java.class", LOADER);
        nulls("null base, french", null, Locale.FRENCH, "java.class", LOADER);
        nulls("null locale", "direct", null, "java.class", LOADER);
        nulls("null locale, bad format", "direct", null, "xml", LOADER);
        nulls("null format", "direct", Locale.ROOT, null, LOADER);
        nulls("null loader", "direct", Locale.ROOT, "java.class", null);
        nulls("null loader, properties", "direct", Locale.ROOT, "java.properties", null);
        nulls("null loader, bad format", "direct", Locale.ROOT, "xml", null);
        nulls("null base, bad format", null, Locale.ROOT, "xml", LOADER);
        load("null name, bad format", new NullName(), "direct", Locale.ROOT, "xml", LOADER);
        load("null name", new NullName(), "direct", Locale.ROOT, "java.class", LOADER);
    }

    static void nulls(String label, String base, Locale locale, String format,
            ClassLoader loader) {
        load(label, CONTROL, base, locale, format, loader);
    }
}
