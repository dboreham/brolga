import java.time.Instant;
import java.util.logging.Level;
import java.util.logging.LogRecord;
import java.util.logging.SimpleFormatter;

/**
 * A record's time through {@code setMillis}, {@code setInstant} and a subclass that overrides
 * {@code getInstant}, which {@link SimpleFormatter} asks and {@code getMillis} does not.
 */
public class LoggingRecordInstant {
    public static void main(String[] args) {
        LogRecord overridden = new LogRecord(Level.INFO, "instant overridden") {
            @Override
            public Instant getInstant() {
                return Instant.ofEpochSecond(86400, 5);
            }
        };
        overridden.setMillis(1720000000123L);
        System.out.print(new SimpleFormatter().format(overridden));
        System.out.println(overridden.getMillis());

        LogRecord millis = new LogRecord(Level.INFO, "millis overridden") {
            @Override
            public long getMillis() {
                return 86400000L;
            }
        };
        millis.setMillis(1720000000123L);
        System.out.print(new SimpleFormatter().format(millis));

        LogRecord record = new LogRecord(Level.INFO, "plain");
        Instant instant = Instant.ofEpochSecond(5, 123456789);
        record.setInstant(instant);
        System.out.println((record.getInstant() == instant) + " " + record.getMillis() + " " + record.getInstant());
        record.setMillis(-1);
        System.out.println(record.getMillis() + " " + record.getInstant() + " " + (record.getInstant() == record.getInstant()));
        record.setInstant(Instant.ofEpochSecond(-2, 999_999_999));
        System.out.println(record.getMillis() + " " + record.getInstant());
        for (Instant bad : new Instant[] {Instant.MAX, Instant.MIN, null}) {
            try {
                record.setInstant(bad);
                System.out.println("accepted " + bad);
            } catch (RuntimeException e) {
                System.out.println(e.getClass().getName() + " " + record.getInstant());
            }
        }
        System.setProperty("java.util.logging.SimpleFormatter.format", "%1$tQ %1$tN %1$s%n");
        System.out.print(new SimpleFormatter().format(record));
        System.out.print(new SimpleFormatter().format(overridden));

        // The formatter asks once, so seconds and nanoseconds are of one instant.
        LogRecord moving = new LogRecord(Level.INFO, "moving") {
            int asked;

            @Override
            public Instant getInstant() {
                System.out.println("getInstant");
                return ++asked % 2 == 1 ? Instant.ofEpochSecond(1, 2) : Instant.ofEpochSecond(3, 4);
            }
        };
        System.out.print(new SimpleFormatter().format(moving));
        System.out.print(new SimpleFormatter().format(moving));
    }
}
