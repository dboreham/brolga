import java.util.Date;
import java.util.logging.Formatter;
import java.util.logging.Handler;
import java.util.logging.Level;
import java.util.logging.LogRecord;
import java.util.logging.Logger;

// A log message's plain {n} element given a Date formats it in the short date and time styles,
// through the argument, as MessageFormat does. Run with TZ=America/Los_Angeles.
public class MessageLoggingDate {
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

    // A program's date may refuse to say its time. That leaves the message as it is, like any failure.
    static final class Refusing extends Date {
        @Override
        public long getTime() {
            throw new UnsupportedOperationException("mine");
        }
    }

    static final class Counted extends Date {
        int asked;

        @Override
        public long getTime() {
            asked++;
            return 0;
        }
    }

    public static void main(String[] args) {
        Logger logger = Logger.getLogger("dates");
        logger.setUseParentHandlers(false);
        Handler handler = new Printing();
        handler.setFormatter(new Formatter() {
            @Override
            public String format(LogRecord record) {
                return formatMessage(record);
            }
        });
        logger.addHandler(handler);
        Date date = new Date(1234567890123L);
        logger.log(Level.INFO, "at {0}", date);
        logger.log(Level.INFO, "{0} then {1}", new Object[] {new Date(0), 12345.5});
        logger.log(Level.INFO, "{0,choice,0#none|1#at {1}}", new Object[] {1, date});
        logger.log(Level.INFO, "refused {0}", new Refusing());
        Counted counted = new Counted();
        logger.log(Level.INFO, "counted {0}", counted);
        System.out.println("asked " + counted.asked);
    }
}
