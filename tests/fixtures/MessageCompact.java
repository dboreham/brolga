import java.text.ChoiceFormat;
import java.text.MessageFormat;
import java.util.Locale;
import java.util.function.Supplier;
import java.util.logging.Formatter;
import java.util.logging.Handler;
import java.util.logging.Level;
import java.util.logging.LogRecord;
import java.util.logging.Logger;

/** The compact number styles, which the library refuses, by every way a pattern reaches it. */
public class MessageCompact {
    static void show(String label, Supplier<Object> call) {
        try {
            System.out.println(label + " | " + call.get());
        } catch (UnsupportedOperationException e) {
            System.out.println(label + " | " + e.getMessage());
        }
    }

    static final class Printing extends Handler {
        @Override
        public void publish(LogRecord record) {
            System.out.println(new Formatter() {
                @Override
                public String format(LogRecord r) {
                    return formatMessage(r);
                }
            }.format(record));
        }

        @Override
        public void flush() {
        }

        @Override
        public void close() {
        }
    }

    public static void main(String[] args) {
        Locale.setDefault(Locale.US);
        Object number = 1234567;
        show("short", () -> new MessageFormat("{0,number,compact_short}", Locale.US).format(new Object[] {number}));
        show("long", () -> new MessageFormat("{0,number,compact_long}").format(new Object[] {number}));
        show("static", () -> MessageFormat.format("{0,number, Compact_Short }", number));
        show("applied", () -> {
            MessageFormat format = new MessageFormat("");
            format.applyPattern("{0,NUMBER,COMPACT_LONG}");
            return format.format(new Object[] {number});
        });
        show("choice", () -> MessageFormat.format("{0,choice,0#'{'0,number,compact_short'}'}", number));
        show("set choice", () -> {
            MessageFormat format = new MessageFormat("{0}");
            format.setFormat(0, new ChoiceFormat("0#{0,number,compact_long}"));
            return format.format(new Object[] {number});
        });
        for (String style : new String[] {"compact_short", "compact_long", args.length > 0 ? args[0] : " COMPACT_short"}) {
            String pattern = "{0,number," + style + "}";
            show("computed " + style, () -> new MessageFormat(pattern).format(new Object[] {number}));
            show("computed static " + style, () -> MessageFormat.format(pattern, number));
        }
        Logger logger = Logger.getLogger("compact");
        logger.setUseParentHandlers(false);
        logger.addHandler(new Printing());
        show("log", () -> {
            logger.log(Level.INFO, "{0,number,compact_short}", number);
            return "logged";
        });
    }
}
