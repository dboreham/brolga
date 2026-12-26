import java.io.IOException;
import java.io.StringReader;
import java.io.UncheckedIOException;
import java.util.Collections;
import java.util.Enumeration;
import java.util.ListResourceBundle;
import java.util.MissingResourceException;
import java.util.PropertyResourceBundle;
import java.util.ResourceBundle;
import java.util.function.Supplier;
import java.util.logging.Formatter;
import java.util.logging.Handler;
import java.util.logging.Level;
import java.util.logging.LogRecord;
import java.util.logging.Logger;
import java.util.logging.SimpleFormatter;

/**
 * System.Logger messages as keys of a resource bundle: the logger's own bundle from
 * System.getLogger(String, ResourceBundle), a bundle passed with one call, and a key the bundle
 * lacks. A handler prints what the formatter makes of each record.
 */
public class ResourceBundleLogging {
    public static class Messages extends ListResourceBundle {
        @Override
        protected Object[][] getContents() {
            return new Object[][] {{"hello", "Bonjour {0}"}, {"bye", "Au revoir"}, {"count", "{0} sur {1}"}};
        }
    }

    public static class Other extends ListResourceBundle {
        @Override
        protected Object[][] getContents() {
            return new Object[][] {{"hello", "Hallo {0}"}};
        }
    }

    static final class Print extends Handler {
        private final Formatter formatter = new Formatter() {
            @Override
            public String format(LogRecord record) {
                return formatMessage(record);
            }
        };

        @Override
        public void publish(LogRecord r) {
            ResourceBundle bundle = r.getResourceBundle();
            String which = bundle == null ? "none" : bundle.getClass().getSimpleName();
            System.out.println("  " + r.getLevel() + " " + r.getLoggerName() + " bundle=" + which
                    + " raw=" + r.getMessage() + " -> " + formatter.format(r));
        }

        @Override
        public void flush() {
        }

        @Override
        public void close() {
        }
    }

    /** Answers any key, and says which it was asked for. */
    public static class Any extends ResourceBundle {
        private final String answer;

        Any(String answer, ResourceBundle parent) {
            this.answer = answer;
            setParent(parent);
        }

        @Override
        protected Object handleGetObject(String key) {
            System.out.println("  asked for " + key);
            return answer;
        }

        @Override
        public Enumeration<String> getKeys() {
            return Collections.emptyEnumeration();
        }
    }

    /** A null key reaches each bundle of the chain, and the library's own two kinds refuse it. */
    static void nullKeys() {
        ResourceBundle property;
        try {
            property = new PropertyResourceBundle(new StringReader("k=v"));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        ResourceBundle[] bundles = {
            new Any("value {0}", null), new Any(null, new Any("from the parent", null)), new Any(null, null),
            new Messages(), new Any(null, new Messages()), property, new Any(null, property),
        };
        for (ResourceBundle bundle : bundles) {
            try {
                System.out.println("null key: " + bundle.getObject(null) + " " + bundle.getString(null));
            } catch (MissingResourceException e) {
                System.out.println("null key missing: " + e.getMessage() + " key=" + e.getKey());
            } catch (NullPointerException e) {
                System.out.println("null key refused");
            }
        }
        try {
            bundles[0].containsKey(null);
        } catch (NullPointerException e) {
            System.out.println("containsKey refused");
        }
        LogRecord record = new LogRecord(Level.INFO, null);
        record.setResourceBundle(bundles[0]);
        record.setParameters(new Object[] {7});
        System.out.println("record without a message: " + new SimpleFormatter().formatMessage(record));
    }

    public static void main(String[] args) {
        nullKeys();
        for (String name : new String[] {"rb", "plain"}) {
            Logger jul = Logger.getLogger(name);
            jul.setUseParentHandlers(false);
            jul.addHandler(new Print());
        }
        ResourceBundle messages = new Messages();
        ResourceBundle other = new Other();
        System.Logger rb = System.getLogger("rb", messages);
        System.out.println("localized logger:");
        rb.log(System.Logger.Level.INFO, "hello", "Max");
        rb.log(System.Logger.Level.INFO, "bye");
        rb.log(System.Logger.Level.WARNING, "count", 3, 4);
        rb.log(System.Logger.Level.INFO, "not a key {0}", "x");
        rb.log(System.Logger.Level.ERROR, "bye", new IllegalStateException("boom"));
        rb.log(System.Logger.Level.INFO, (Supplier<String>) () -> "hello");
        rb.log(System.Logger.Level.INFO, (Object) "bye");
        rb.log(System.Logger.Level.INFO, other, "hello", "Ada");
        rb.log(System.Logger.Level.INFO, (ResourceBundle) null, "hello", "Null");
        rb.log(System.Logger.Level.DEBUG, "hello", "hidden");
        System.out.println("plain logger:");
        System.Logger plain = System.getLogger("plain");
        plain.log(System.Logger.Level.INFO, "hello", "Max");
        plain.log(System.Logger.Level.INFO, messages, "hello", "Bob");
        plain.log(System.Logger.Level.INFO, messages, "bye", (Throwable) null);
        System.out.println("same name, two loggers equal=" + rb.equals(System.getLogger("rb", messages))
                + " plain equal=" + rb.equals(plain) + " name=" + rb.getName());
        try {
            System.getLogger("rb", null);
        } catch (NullPointerException e) {
            System.out.println("null bundle NPE");
        }
    }
}
