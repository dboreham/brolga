import java.io.IOException;
import java.io.StringReader;
import java.util.Arrays;
import java.util.Collections;
import java.util.Enumeration;
import java.util.ListResourceBundle;
import java.util.MissingResourceException;
import java.util.PropertyResourceBundle;
import java.util.ResourceBundle;
import java.util.concurrent.Callable;
import java.util.logging.Level;
import java.util.logging.LogRecord;
import java.util.logging.SimpleFormatter;

/**
 * A null key asked of a bundle: a bundle of the program's own gets it from {@code getObject},
 * {@code getString}, {@code getStringArray} and {@code formatMessage}, also as a parent, and the
 * library's own bundles throw.
 */
public class BundleNullKey {
    static final class Own extends ResourceBundle {
        final String id;
        final Object answer;

        Own(String id, Object answer) {
            this.id = id;
            this.answer = answer;
        }

        Own(String id, Object answer, ResourceBundle parent) {
            this(id, answer);
            setParent(parent);
        }

        @Override
        protected Object handleGetObject(String key) {
            System.out.println("  " + id + " asked for " + key);
            return answer;
        }

        @Override
        public Enumeration<String> getKeys() {
            return Collections.emptyEnumeration();
        }
    }

    public static class Listed extends ListResourceBundle {
        @Override
        protected Object[][] getContents() {
            System.out.println("  contents");
            return new Object[][] {{"a", "b"}};
        }

        Listed under(ResourceBundle parent) {
            setParent(parent);
            return this;
        }
    }

    static void t(String name, Callable<Object> call) {
        try {
            System.out.println(name + ": " + call.call());
        } catch (MissingResourceException e) {
            System.out.println(name + ": " + e.getMessage() + " | key " + e.getKey() + " | " + e.getClassName());
        } catch (Exception e) {
            System.out.println(name + ": " + e.getClass().getSimpleName());
        }
    }

    public static void main(String[] args) throws IOException {
        System.out.println(new Own("first", "the null key").getObject(null));
        t("object", () -> new Own("own", "x").getObject(null));
        t("string", () -> new Own("own", "x").getString(null));
        t("array", () -> Arrays.toString(new Own("own", new String[] {"p"}).getStringArray(null)));
        t("string of an array", () -> new Own("own", new String[0]).getString(null));
        t("missing", () -> new Own("own", null).getObject(null));
        t("object from a parent", () -> new Own("child", null, new Own("parent", "up")).getObject(null));
        t("string from a parent", () -> new Own("child", null, new Own("parent", "up")).getString(null));
        t("array from a parent", () -> Arrays.toString(
                new Own("child", null, new Own("parent", new String[] {"q"})).getStringArray(null)));
        t("missing in both", () -> new Own("child", null, new Own("parent", null)).getObject(null));
        t("containsKey", () -> new Own("own", "x").containsKey(null));

        Listed listed = new Listed();
        t("list object", () -> listed.getObject(null));
        t("list object again", () -> listed.getObject(null));
        t("list string", () -> new Listed().getString(null));
        t("list array", () -> new Listed().getStringArray(null));
        t("list containsKey", () -> new Listed().containsKey(null));
        PropertyResourceBundle properties = new PropertyResourceBundle(new StringReader("a=b"));
        t("properties object", () -> properties.getObject(null));
        t("properties string", () -> properties.getString(null));
        t("properties array", () -> properties.getStringArray(null));
        t("properties containsKey", () -> properties.containsKey(null));
        t("own over a list", () -> new Own("child", null, new Listed()).getObject(null));
        t("own over properties", () -> new Own("child", null, properties).getString(null));
        t("own answers over a list", () -> new Own("child", "won", new Listed()).getString(null));
        t("list over own", () -> new Listed().under(new Own("parent", "p")).getObject(null));

        LogRecord record = new LogRecord(Level.INFO, null);
        record.setResourceBundle(new Own("record's", null));
        t("record without a message, key missing", () -> new SimpleFormatter().formatMessage(record));
        record.setResourceBundle(new Own("record's", "from the bundle"));
        t("record without a message", () -> new SimpleFormatter().formatMessage(record));
        record.setResourceBundle(new Listed());
        t("record without a message, list bundle", () -> new SimpleFormatter().formatMessage(record));
    }
}
