import java.util.*;

/** The default control over bundle classes: their names, initialization order and failures. */
public class BundleClassCalls {
    public static class Text extends ListResourceBundle {
        static {
            System.out.println("    initialize Text");
        }

        @Override
        protected Object[][] getContents() {
            return new Object[0][];
        }
    }

    public static class Text_fr extends ListResourceBundle {
        static {
            System.out.println("    initialize Text_fr");
        }

        @Override
        protected Object[][] getContents() {
            return new Object[0][];
        }
    }

    public static class Text_fr_CA extends ListResourceBundle {
        static {
            System.out.println("    initialize Text_fr_CA");
        }

        @Override
        protected Object[][] getContents() {
            return new Object[0][];
        }
    }

    public static class Failing extends ListResourceBundle {
        static final int VALUE = fail();

        static int fail() {
            throw new IllegalStateException("broken");
        }

        @Override
        protected Object[][] getContents() {
            return new Object[0][];
        }
    }

    public static void main(String[] args) {
        Locale.setDefault(Locale.GERMANY);
        ResourceBundle.Control traced = new ResourceBundle.Control() {
            @Override
            public String toBundleName(String baseName, Locale locale) {
                String bundleName = super.toBundleName(baseName, locale);
                System.out.println("    toBundleName " + bundleName);
                return bundleName;
            }
        };
        // Each name is a constant at its call, so that the compiler finds the classes.
        ResourceBundle text = ResourceBundle.getBundle("BundleClassCalls$Text", Locale.CANADA_FRENCH, traced);
        System.out.println("  => " + text.getClass().getName() + " " + text.getLocale());
        try {
            ResourceBundle.getBundle("BundleClassCalls$Failing");
        } catch (MissingResourceException e) {
            System.out.println(e.getMessage());
            for (Throwable cause = e.getCause(); cause != null; cause = cause.getCause()) {
                System.out.println("  cause " + cause.getClass().getName());
            }
        }
    }
}
