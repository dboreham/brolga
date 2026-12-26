import java.text.MessageFormat;
import java.util.logging.Formatter;
import java.util.logging.Handler;
import java.util.logging.Level;
import java.util.logging.LogRecord;
import java.util.logging.Logger;

// Log messages with parameters, substituted by Formatter.formatMessage through MessageFormat with
// the message read at run time. The program makes no Date, so it links no date formatting.
public class MessageLogging {
    static final class Printing extends Handler {
        @Override
        public void publish(LogRecord record) {
            System.out.println(record.getLevel() + " " + getFormatter().formatMessage(record));
        }

        @Override
        public void flush() {
        }

        @Override
        public void close() {
        }
    }

    static final class Refusing extends Number {
        @Override
        public int intValue() {
            throw new UnsupportedOperationException("int");
        }

        @Override
        public long longValue() {
            throw new UnsupportedOperationException("long");
        }

        @Override
        public float floatValue() {
            throw new UnsupportedOperationException("float");
        }

        @Override
        public double doubleValue() {
            throw new UnsupportedOperationException("double");
        }
    }

    /** An argument's exception that cannot say what it is. */
    static final class Unreadable extends UnsupportedOperationException {
        @Override
        public String toString() {
            throw new IllegalStateException("toString");
        }

        @Override
        public String getMessage() {
            throw new IllegalStateException("getMessage");
        }
    }

    static final class Unreadably extends Number {
        @Override
        public int intValue() {
            throw new Unreadable();
        }

        @Override
        public long longValue() {
            throw new Unreadable();
        }

        @Override
        public float floatValue() {
            throw new Unreadable();
        }

        @Override
        public double doubleValue() {
            throw new Unreadable();
        }
    }

    /** Answers 0, then 1, and so on, so that each asking shows. */
    static final class Counting extends Number {
        int asked;

        @Override
        public int intValue() {
            return asked++;
        }

        @Override
        public long longValue() {
            return asked++;
        }

        @Override
        public float floatValue() {
            return asked++;
        }

        @Override
        public double doubleValue() {
            return asked++;
        }
    }

    public static void main(String[] args) {
        Logger logger = Logger.getLogger("messages");
        logger.setUseParentHandlers(false);
        Handler handler = new Printing();
        handler.setFormatter(new Formatter() {
            @Override
            public String format(LogRecord record) {
                return formatMessage(record);
            }
        });
        logger.addHandler(handler);
        int n = args.length + 3;
        logger.info("hello " + n);
        logger.log(Level.INFO, "hello {0}", n);
        logger.log(Level.WARNING, "{0} of {1,number,#.##} and {1,number,percent}", new Object[] {"part", 0.125});
        logger.log(Level.INFO, "{0,choice,0#none|1#one|1<{0,number,integer} items}", 7);
        logger.log(Level.INFO, "'{0}' is quoted, {0} is not, {1} is missing", "x");
        logger.log(Level.INFO, "a bad pattern {x} is left as written", 1);
        logger.log(Level.INFO, "no parameters {0}");
        logger.log(Level.INFO, "{0} and {1}", new Object[] {null, 'c'});

        // An argument's own exception is a formatting failure like any other, whatever its class.
        Object refusing = new Object() {
            @Override
            public String toString() {
                throw new UnsupportedOperationException("the argument's own");
            }
        };
        logger.log(Level.INFO, "{0}", refusing);
        logger.log(Level.INFO, "{1} then {0}", new Object[] {refusing, "x"});
        logger.log(Level.INFO, "{0}", new Refusing());
        logger.log(Level.INFO, "{0,number}", new Refusing());
        logger.log(Level.INFO, "{0,choice,0#none|1#some}", new Refusing());
        logger.log(Level.INFO, "{0,choice,0#{1}}", new Object[] {1, refusing});

        Object unreadable = new Object() {
            @Override
            public String toString() {
                throw new Unreadable();
            }
        };
        logger.log(Level.INFO, "{0}", unreadable);
        logger.log(Level.INFO, "{0}", new Unreadably());
        logger.log(Level.INFO, "{0,number}", new Unreadably());
        logger.log(Level.INFO, "{0,choice,0#none|1#some}", new Unreadably());

        // A choice element asks its number again for the text it writes, or for the nested element.
        String[] choices = {"{0,choice,0#zero|1#one|2#two}", "{0,choice,0#zero|1#{0}}", "{0,choice,0#'{'0'}'|1#one}"};
        for (String choice : choices) {
            Counting logged = new Counting();
            logger.log(Level.INFO, choice, logged);
            System.out.println("asked " + logged.asked);
        }
        // Constant patterns, so that formatting them links no date formatting.
        Counting plain = new Counting();
        System.out.println(MessageFormat.format("{0,choice,0#zero|1#one|2#two}", plain) + " asked " + plain.asked);
        Counting braceSecond = new Counting();
        System.out.println(MessageFormat.format("{0,choice,0#zero|1#{0}}", braceSecond) + " asked " + braceSecond.asked);
        Counting braceFirst = new Counting();
        System.out.println(
                MessageFormat.format("{0,choice,0#'{'0'}'|1#one}", braceFirst) + " asked " + braceFirst.asked);
        try {
            MessageFormat.format("{0}", refusing);
        } catch (UnsupportedOperationException e) {
            System.out.println("format: " + e.getMessage());
        }
    }
}
