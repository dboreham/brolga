import java.util.*;

/**
 * The default {@code newBundle}: the legacy codes of Hebrew, Indonesian and Yiddish, and bundle
 * classes that fail to be constructed or initialized. The test adds the properties files.
 */
public class BundleLegacyCalls {
    public static class Text extends ListResourceBundle {
        @Override
        protected Object[][] getContents() {
            return new Object[][] {{getClass().getSimpleName(), ""}, {"root", "Text"}};
        }
    }

    public static class Text_iw extends Text {}

    public static class Text_iw_IL extends Text {}

    public static class Text_in extends Text {}

    public static class Text_ji extends Text {}

    public static class Both extends Text {}

    public static class Both_he extends Text {}

    public static class Both_iw extends Text {}

    public static class Throws extends Text {
        public Throws() {
            throw new IllegalStateException("exception");
        }
    }

    public static class ThrowsChecked extends Text {
        public ThrowsChecked() throws Exception {
            throw new Exception("checked");
        }
    }

    public static class ThrowsError extends Text {
        public ThrowsError() {
            throw new AssertionError("error");
        }
    }

    public static class ThrowsInitializerError extends Text {
        public ThrowsInitializerError() {
            throw new ExceptionInInitializerError("from the constructor");
        }
    }

    public static class Legacy_iw extends Text {
        public Legacy_iw() {
            throw new AssertionError("legacy");
        }
    }

    public static class Current_he extends Text {
        public Current_he() {
            throw new IllegalStateException("current");
        }
    }

    public static class Current_iw extends Text {}

    public static class Initializer extends Text {
        static final int VALUE = fail();

        static int fail() {
            throw new IllegalStateException("initializer");
        }
    }

    public static class InitializerError extends Text {
        static {
            if (Text.class != null) {
                throw new AssertionError("initializer error");
            }
        }
    }

    /** Prints each name that {@code newBundle} derives and what it answers. */
    static class Traced extends ResourceBundle.Control {
        @Override
        public ResourceBundle newBundle(String baseName, Locale locale, String format,
                ClassLoader loader, boolean reload)
                throws IllegalAccessException, InstantiationException, java.io.IOException {
            System.out.println("    newBundle " + locale + " " + format);
            ResourceBundle bundle = super.newBundle(baseName, locale, format, loader, reload);
            if (bundle != null) {
                System.out.println("      found " + bundle.getClass().getSimpleName() + " "
                        + new TreeSet<>(bundle.keySet()));
            }
            return bundle;
        }

        @Override
        public Locale getFallbackLocale(String baseName, Locale locale) {
            return null;
        }
    }

    /** Names every bundle from a pattern, in which {@code %} stands for the language. */
    static class Shaped extends Traced {
        final String pattern;

        Shaped(String pattern) {
            this.pattern = pattern;
        }

        @Override
        public String toBundleName(String baseName, Locale locale) {
            if (pattern == null) {
                return null;
            }
            return locale.getLanguage().isEmpty()
                    ? baseName : pattern.replace("%", locale.getLanguage());
        }
    }

    static void print(ResourceBundle bundle) {
        System.out.println("  => " + bundle.getClass().getSimpleName() + " base="
                + bundle.getBaseBundleName() + " locale=" + bundle.getLocale() + " keys="
                + new TreeSet<>(bundle.keySet()));
    }

    static void printFailure(Throwable failure) {
        for (Throwable t = failure; t != null; t = t.getCause()) {
            System.out.println("  " + t.getClass().getName());
        }
        if (failure instanceof MissingResourceException) {
            System.out.println("  " + failure.getMessage());
            System.out.println("  reflective "
                    + (failure.getCause() instanceof ReflectiveOperationException));
        }
    }

    static void names() {
        System.out.println("names");
        // Each name is a constant at its call, so that the compiler finds the classes.
        for (Locale locale : new Locale[] {Locale.of("he", "IL"), Locale.of("iw"),
                Locale.forLanguageTag("in"), Locale.of("yi"), Locale.of("ji"),
                new Locale.Builder().setLanguage("he").setScript("Hebr").setRegion("IL").build()}) {
            System.out.println(" " + locale);
            print(ResourceBundle.getBundle("BundleLegacyCalls$Text", locale, new Traced()));
            print(ResourceBundle.getBundle("file", locale, new Traced()));
            ResourceBundle.clearCache();
        }
        // The current code comes first, and each format tries both codes before the next does.
        print(ResourceBundle.getBundle("BundleLegacyCalls$Both", Locale.of("he"), new Traced()));
        print(ResourceBundle.getBundle("both", Locale.of("he"), new Traced()));
        print(ResourceBundle.getBundle("BundleLegacyCalls$Text", Locale.of("he")));
        print(ResourceBundle.getBundle("file", Locale.of("he")));
    }

    static void shapes() {
        System.out.println("shapes");
        for (String pattern : new String[] {"shape_%", "shape_%_x", "shape_%x", "other_%",
                "%_shape", "shape_iw_%", null}) {
            System.out.println(" " + pattern);
            ResourceBundle.clearCache();
            try {
                print(ResourceBundle.getBundle("shape", Locale.of("he"), new Shaped(pattern)));
            } catch (NullPointerException | MissingResourceException e) {
                System.out.println("  " + e.getClass().getName());
            }
        }
    }

    static void failures() {
        System.out.println("failures");
        for (int round = 0; round < 2; round++) {
            ResourceBundle.clearCache();
            try {
                ResourceBundle.getBundle("BundleLegacyCalls$Throws");
            } catch (Throwable t) {
                printFailure(t);
            }
            try {
                ResourceBundle.getBundle("BundleLegacyCalls$ThrowsChecked");
            } catch (Throwable t) {
                printFailure(t);
            }
            try {
                ResourceBundle.getBundle("BundleLegacyCalls$ThrowsError");
            } catch (Throwable t) {
                printFailure(t);
            }
            try {
                ResourceBundle.getBundle("BundleLegacyCalls$ThrowsInitializerError");
            } catch (Throwable t) {
                printFailure(t);
            }
            try {
                ResourceBundle.getBundle("BundleLegacyCalls$Legacy", Locale.of("he"), new Traced());
            } catch (Throwable t) {
                printFailure(t);
            }
            // A failure under the current code ends the attempt, though the legacy class works.
            try {
                ResourceBundle.getBundle("BundleLegacyCalls$Current", Locale.of("he"), new Traced());
            } catch (Throwable t) {
                printFailure(t);
            }
            try {
                ResourceBundle.getBundle("BundleLegacyCalls$Initializer");
            } catch (Throwable t) {
                printFailure(t);
            }
            try {
                ResourceBundle.getBundle("BundleLegacyCalls$InitializerError");
            } catch (Throwable t) {
                printFailure(t);
            }
        }
    }

    public static void main(String[] args) {
        Locale.setDefault(Locale.GERMANY);
        names();
        shapes();
        failures();
    }
}
