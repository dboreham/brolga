import java.util.List;
import java.util.Locale;
import java.util.logging.Formatter;
import java.util.logging.Handler;
import java.util.logging.Level;
import java.util.logging.LogRecord;
import java.util.logging.Logger;

/** A log message with each format type and style of MessageFormat's table. */
public class MessageLogElements {
    static final class Printing extends Handler {
        @Override
        public void publish(LogRecord record) {
            System.out.println(record.getMessage() + " | " + new Formatter() {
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
        Logger logger = Logger.getLogger("elements");
        logger.setUseParentHandlers(false);
        logger.addHandler(new Printing());
        String[] plain = {"number", "number,integer", "number,currency", "number,percent", "number,#,##0.0",
            "choice,0#none|1<many"};
        for (String element : plain) {
            logger.log(Level.INFO, "{0," + element + "}", 5);
        }
        String[] refused = {"date", "date,short", "date,medium", "date,long", "date,full", "date,yyyy", "time",
            "time,short", "time,medium", "time,long", "time,full", "time,HH", "list", "list,or", "list,unit",
            "dtf_date", "dtf_date,short", "dtf_date,medium", "dtf_date,long", "dtf_date,full", "dtf_date,yyyy",
            "dtf_time", "dtf_time,short", "dtf_datetime", "dtf_datetime,full", "BASIC_ISO_DATE", "ISO_LOCAL_DATE",
            "ISO_OFFSET_DATE", "ISO_DATE", "ISO_LOCAL_TIME", "ISO_OFFSET_TIME", "ISO_TIME", "ISO_LOCAL_DATE_TIME",
            "ISO_OFFSET_DATE_TIME", "ISO_ZONED_DATE_TIME", "ISO_DATE_TIME", "ISO_ORDINAL_DATE", "ISO_WEEK_DATE",
            "ISO_INSTANT", "RFC_1123_DATE_TIME", "number,compact_short", "number,compact_long",
            "choice,0#'{'1,list'}'"};
        for (String element : refused) {
            try {
                logger.log(Level.INFO, "{0," + element + "}", new Object[] {5, List.of("a", "b")});
            } catch (UnsupportedOperationException e) {
                System.out.println("{0," + element + "} refused: " + e.getMessage());
            }
        }
    }
}
