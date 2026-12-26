import java.util.logging.Level;
import java.util.logging.LogRecord;
import java.util.logging.SimpleFormatter;

/** What {@code SimpleFormatter} prints for {@code %2$s}, the source of a record. */
public class LoggingSourceText {
    static void print(SimpleFormatter formatter, LogRecord record) {
        try {
            System.out.print(formatter.format(record));
        } catch (IllegalStateException e) {
            System.out.println("threw " + e.getMessage());
        }
    }

    public static void main(String[] args) {
        System.setProperty("java.util.logging.SimpleFormatter.format", "[%2$s] [%3$s]%n");
        SimpleFormatter formatter = new SimpleFormatter();
        String[] values = {null, "", "name"};
        for (String type : values) {
            for (String method : values) {
                for (String logger : values) {
                    LogRecord record = new LogRecord(Level.INFO, "m");
                    record.setSourceClassName(type);
                    record.setSourceMethodName(method);
                    record.setLoggerName(logger);
                    print(formatter, record);
                }
            }
        }
        // Only one of the two set, the other left to be inferred outside a logging call.
        LogRecord typeOnly = new LogRecord(Level.INFO, "m");
        typeOnly.setSourceClassName("Type");
        print(formatter, typeOnly);
        LogRecord methodOnly = new LogRecord(Level.INFO, "m");
        methodOnly.setSourceMethodName("method");
        print(formatter, methodOnly);
        // Without a source class the method name is not asked for.
        print(formatter, new LogRecord(Level.INFO, "m") {
            @Override
            public String getSourceMethodName() {
                throw new IllegalStateException("method asked");
            }
        });
        print(formatter, new LogRecord(Level.INFO, "m") {
            @Override
            public String getSourceClassName() {
                throw new IllegalStateException("class asked");
            }
        });
        print(formatter, new LogRecord(Level.INFO, "m") {
            @Override
            public String getSourceClassName() {
                return "Overridden";
            }

            @Override
            public String getSourceMethodName() {
                return "both";
            }

            @Override
            public String getLoggerName() {
                return "logger";
            }
        });
    }
}
