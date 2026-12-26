// java.util.logging.Formatter.formatMessage on OpenJDK 25 with a record and a bundle that are the
// program's own classes: which of their methods are asked, in which order and how often, what
// happens when one of them or an argument throws, and whether the formatter's monitor is held.
// classlib's Formatter.formatMessage follows this output.
//
// Run: java tests/probes/FormatMessageCalls.java
import java.lang.reflect.Modifier;
import java.util.Collections;
import java.util.Enumeration;
import java.util.MissingResourceException;
import java.util.ResourceBundle;
import java.util.Set;
import java.util.logging.Formatter;
import java.util.logging.Level;
import java.util.logging.LogRecord;
import java.util.logging.SimpleFormatter;

public class FormatMessageCalls {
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

    static class Record extends LogRecord {
        Throwable fromMessage;
        Throwable fromParameters;
        Throwable fromBundle;
        boolean changing;
        int messages;
        int parameters;

        Record(String message, ResourceBundle bundle, Object... params) {
            super(Level.INFO, message);
            super.setResourceBundle(bundle);
            super.setParameters(params);
        }

        @Override
        public String getMessage() {
            say("getMessage");
            if (fromMessage != null) {
                FormatMessageCalls.<RuntimeException>sneak(fromMessage);
            }
            messages++;
            return changing ? super.getMessage() + " message" + messages : super.getMessage();
        }

        @Override
        public Object[] getParameters() {
            say("getParameters");
            if (fromParameters != null) {
                FormatMessageCalls.<RuntimeException>sneak(fromParameters);
            }
            parameters++;
            return changing ? new Object[] {"parameters" + parameters} : super.getParameters();
        }

        @Override
        public ResourceBundle getResourceBundle() {
            say("getResourceBundle");
            if (fromBundle != null) {
                FormatMessageCalls.<RuntimeException>sneak(fromBundle);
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

    static class Bundle extends ResourceBundle {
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
                FormatMessageCalls.<RuntimeException>sneak(fromLookup);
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

        @Override
        protected Set<String> handleKeySet() {
            say(name + ".handleKeySet");
            return super.handleKeySet();
        }
    }

    public static class Named extends java.util.ListResourceBundle {
        @Override
        protected Object[][] getContents() {
            return new Object[][] {{"k", "named"}};
        }
    }

    static void run(String label, LogRecord record) {
        System.out.println(label);
        try {
            String result = FORMATTER.formatMessage(record);
            System.out.println("  = " + result);
        } catch (Throwable t) {
            String text = t instanceof ClassCastException ? "" : ": " + t.getMessage();
            System.out.println("  ! " + t.getClass().getName() + text);
        }
    }

    static Object argument(Throwable failure) {
        return new Object() {
            @Override
            public String toString() {
                say("argument.toString");
                if (failure != null) {
                    FormatMessageCalls.<RuntimeException>sneak(failure);
                }
                return "argument";
            }
        };
    }

    public static void main(String[] args) throws Exception {
        Object[] none = null;
        for (String message : new String[] {"k", "k {0}", null}) {
            run("no bundle, " + message + ", null parameters", new Record(message, null, none));
            run("no bundle, " + message + ", empty", new Record(message, null));
            run("no bundle, " + message + ", one", new Record(message, null, argument(null)));
            run("lacking, " + message + ", null parameters", new Record(message, new Bundle("b", null), none));
            run("lacking, " + message + ", one", new Record(message, new Bundle("b", null), argument(null)));
        }
        for (Object value : new Object[] {"text", "text {0}", "bad {0} {", "it's {0}", "it's", "", 5}) {
            run("has " + value + ", null parameters", new Record("k", new Bundle("b", value), none));
            run("has " + value + ", empty", new Record("k", new Bundle("b", value)));
            run("has " + value + ", one", new Record("k", new Bundle("b", value), argument(null)));
        }
        run("has, null message, null parameters", new Record(null, new Bundle("b", "text"), none));
        Bundle child = new Bundle("child", null);
        child.chain(new Bundle("parent", "from parent {0}"));
        run("parent has", new Record("k", child, "x"));
        for (String message : new String[] {"{0}", "it's", "it's {x}", "{x} {0}", "{0} {", "{\u0661} it's", "{ 0} it's",
            "{} it's", "{", "'{0}'"}) {
            run("no bundle, " + message, new Record(message, null, argument(null)));
        }
        for (String message : new String[] {"k {0}", "plain"}) {
            Record changing = new Record(message, null, "x");
            changing.changing = true;
            run("changing " + message, changing);
            Record looked = new Record("k", new Bundle("b", null), "x");
            looked.changing = true;
            run("changing with bundle", looked);
        }
        Record named = new Record("k", null, none);
        named.setResourceBundleName("FormatMessageCalls$Named");
        run("a bundle name and no bundle", named);

        System.out.println("-- a call that throws");
        Throwable[] failures = {new IllegalStateException("ise"), new IllegalArgumentException("iae"),
            new UnsupportedOperationException("uoe"), new NullPointerException("npe"),
            new MissingResourceException("mre", "c", "k"), new ClassCastException("cce"), new Error("error"),
            new StackOverflowError("soe"), new Exception("checked"), new Plain()};
        for (Throwable failure : failures) {
            String what = failure.getClass().getSimpleName();
            Record a = new Record("k {0}", new Bundle("b", "text"), "x");
            a.fromMessage = failure;
            run(what + " from getMessage", a);
            Record p = new Record("k {0}", null, "x");
            p.fromParameters = failure;
            run(what + " from getParameters", p);
            Record r = new Record("k {0}", null, "x");
            r.fromBundle = failure;
            run(what + " from getResourceBundle", r);
            Bundle bundle = new Bundle("b", "text {0}");
            bundle.fromLookup = failure;
            run(what + " from handleGetObject", new Record("k", bundle, "x"));
            Bundle again = new Bundle("b", "text");
            again.fromLookup = failure;
            run(what + " from handleGetObject, key with a reference", new Record("k {0}", again, "x"));
            run(what + " from an argument", new Record("{0}", null, argument(failure)));
        }

        System.out.println("-- the monitor");
        for (Class<?> c : new Class<?>[] {Formatter.class}) {
            int modifiers = c.getMethod("formatMessage", LogRecord.class).getModifiers();
            System.out.println("isSynchronized " + Modifier.isSynchronized(modifiers));
        }
        Thread other = new Thread(() -> System.out.println("other thread = "
                + FORMATTER.formatMessage(new LogRecord(Level.INFO, "from the other thread"))));
        synchronized (FORMATTER) {
            other.start();
            other.join(2000);
            System.out.println("finished while the monitor was held: " + !other.isAlive());
        }
        other.join();
    }
}
