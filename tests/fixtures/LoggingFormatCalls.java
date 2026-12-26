import java.util.Collections;
import java.util.Enumeration;
import java.util.ListResourceBundle;
import java.util.MissingResourceException;
import java.util.ResourceBundle;
import java.util.Set;
import java.util.logging.Formatter;
import java.util.logging.Level;
import java.util.logging.LogRecord;
import java.util.logging.SimpleFormatter;

// Formatter.formatMessage with a record and a bundle that are the program's own classes: which of
// their methods are asked, in which order and how often, what happens when one of them or an
// argument throws, and that no monitor is held.
public class LoggingFormatCalls {
    static final Formatter FORMATTER = new SimpleFormatter();

    static void say(String s) {
        System.out.println("    " + s + (Thread.holdsLock(FORMATTER) ? " (locked)" : ""));
    }

    @SuppressWarnings("unchecked")
    static <T extends Throwable> void sneak(Throwable t) throws T {
        throw (T) t;
    }

    static final class Plain extends Throwable {
        Plain() {
            super("plain");
        }
    }

    static final class Asked extends LogRecord {
        Throwable fromMessage;
        Throwable fromParameters;
        Throwable fromBundle;
        boolean changing;
        int messages;
        int parameters;

        Asked(String message, ResourceBundle bundle, Object... params) {
            super(Level.INFO, message);
            super.setResourceBundle(bundle);
            super.setParameters(params);
        }

        @Override
        public String getMessage() {
            say("getMessage");
            if (fromMessage != null) {
                LoggingFormatCalls.<RuntimeException>sneak(fromMessage);
            }
            messages++;
            return changing ? super.getMessage() + " message" + messages : super.getMessage();
        }

        @Override
        public Object[] getParameters() {
            say("getParameters");
            if (fromParameters != null) {
                LoggingFormatCalls.<RuntimeException>sneak(fromParameters);
            }
            parameters++;
            return changing ? new Object[] {"parameters" + parameters} : super.getParameters();
        }

        @Override
        public ResourceBundle getResourceBundle() {
            say("getResourceBundle");
            if (fromBundle != null) {
                LoggingFormatCalls.<RuntimeException>sneak(fromBundle);
            }
            return super.getResourceBundle();
        }

        @Override
        public String getResourceBundleName() {
            say("getResourceBundleName");
            return super.getResourceBundleName();
        }

        @Override
        public Level getLevel() {
            say("getLevel");
            return super.getLevel();
        }

        @Override
        public String getLoggerName() {
            say("getLoggerName");
            return super.getLoggerName();
        }

        @Override
        public Throwable getThrown() {
            say("getThrown");
            return super.getThrown();
        }
    }

    static final class Bundle extends ResourceBundle {
        final String name;
        final Object value;
        Throwable fromLookup;

        Bundle(String name, Object value) {
            this.name = name;
            this.value = value;
        }

        void chain(ResourceBundle next) {
            setParent(next);
        }

        @Override
        protected Object handleGetObject(String key) {
            say(name + ".handleGetObject(" + key + ")");
            if (fromLookup != null) {
                LoggingFormatCalls.<RuntimeException>sneak(fromLookup);
            }
            return "k".equals(key) ? value : null;
        }

        @Override
        public Enumeration<String> getKeys() {
            say(name + ".getKeys");
            return Collections.enumeration(Collections.singletonList("k"));
        }

        @Override
        public boolean containsKey(String key) {
            say(name + ".containsKey");
            return super.containsKey(key);
        }

        @Override
        public Set<String> keySet() {
            say(name + ".keySet");
            return super.keySet();
        }
    }

    static final class Listed extends ListResourceBundle {
        @Override
        protected Object[][] getContents() {
            return new Object[][] {{"k", "listed {0}"}};
        }
    }

    /** The class alone for an exception the library words itself. */
    static void run(String label, LogRecord record) {
        System.out.println(label);
        try {
            String result = FORMATTER.formatMessage(record);
            System.out.println("  = " + result);
        } catch (Throwable t) {
            boolean own = t instanceof ClassCastException || t instanceof NullPointerException;
            System.out.println("  ! " + t.getClass().getName() + (own ? "" : ": " + t.getMessage()));
        }
    }

    static Object argument(Throwable failure) {
        return new Object() {
            @Override
            public String toString() {
                say("argument.toString");
                if (failure != null) {
                    LoggingFormatCalls.<RuntimeException>sneak(failure);
                }
                return "argument";
            }
        };
    }

    public static void main(String[] args) {
        Object[] none = null;
        for (String message : new String[] {"k", "k {0}", null}) {
            run("no bundle, " + message + ", null parameters", new Asked(message, null, none));
            run("no bundle, " + message + ", empty", new Asked(message, null));
            run("no bundle, " + message + ", one", new Asked(message, null, argument(null)));
        }
        for (String message : new String[] {"k", "k {0}"}) {
            run("lacking, " + message + ", null parameters", new Asked(message, new Bundle("b", null), none));
            run("lacking, " + message + ", one", new Asked(message, new Bundle("b", null), argument(null)));
        }
        for (Object value : new Object[] {"text", "text {0}", "bad {0} {", "it's {0}", "it's", "", 5}) {
            run("has " + value + ", null parameters", new Asked("k", new Bundle("b", value), none));
            run("has " + value + ", empty", new Asked("k", new Bundle("b", value)));
            run("has " + value + ", one", new Asked("k", new Bundle("b", value), argument(null)));
        }
        run("a list bundle, null message", new Asked(null, new Listed(), "x"));
        run("a list bundle", new Asked("k", new Listed(), "x"));
        Bundle child = new Bundle("child", null);
        child.chain(new Bundle("parent", "from parent {0}"));
        run("parent has", new Asked("k", child, "x"));
        for (String message : new String[] {"{0}", "it's", "it's {x}", "{x} {0}", "{0} {", "{\u0661} it's",
            "{ 0} it's", "{} it's", "{", "'{0}'"}) {
            run("no bundle, " + message, new Asked(message, null, argument(null)));
        }
        for (String message : new String[] {"k {0}", "plain"}) {
            Asked changing = new Asked(message, null, "x");
            changing.changing = true;
            run("changing " + message, changing);
        }
        Asked looked = new Asked("k", new Bundle("b", null), "x");
        looked.changing = true;
        run("changing with bundle", looked);
        Asked named = new Asked("k", null, none);
        named.setResourceBundleName("a.bundle.Name");
        run("a bundle name and no bundle", named);

        System.out.println("-- a call that throws");
        Throwable[] failures = {new IllegalStateException("ise"), new IllegalArgumentException("iae"),
            new UnsupportedOperationException("uoe"), new NullPointerException("npe"),
            new MissingResourceException("mre", "c", "k"), new ClassCastException("cce"), new Error("error"),
            new StackOverflowError("soe"), new Exception("checked"), new Plain()};
        for (Throwable failure : failures) {
            String what = failure.getClass().getSimpleName();
            Asked a = new Asked("k {0}", new Bundle("b", "text"), "x");
            a.fromMessage = failure;
            run(what + " from getMessage", a);
            Asked p = new Asked("k {0}", null, "x");
            p.fromParameters = failure;
            run(what + " from getParameters", p);
            Asked r = new Asked("k {0}", null, "x");
            r.fromBundle = failure;
            run(what + " from getResourceBundle", r);
            Bundle bundle = new Bundle("b", "text {0}");
            bundle.fromLookup = failure;
            run(what + " from handleGetObject", new Asked("k", bundle, "x"));
            Bundle again = new Bundle("b", "text");
            again.fromLookup = failure;
            run(what + " from handleGetObject, key with a reference", new Asked("k {0}", again, "x"));
            run(what + " from an argument", new Asked("{0}", null, argument(failure)));
        }
    }
}
