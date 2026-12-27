import java.util.logging.Handler;
import java.util.logging.LogRecord;
import java.util.logging.Logger;

/**
 * A handler that a shutdown hook adds first is closed all the same. Whether the JVM's closing runs
 * before or after the hook's lines is a race there, so the test reads only this program's output.
 */
public class LoggingShutdownLateAdd {
    public static void main(String[] args) {
        Logger logger = Logger.getLogger("a");
        logger.setUseParentHandlers(false);
        Runtime.getRuntime().addShutdownHook(new Thread(() -> {
            logger.addHandler(new Handler() {
                @Override public void publish(LogRecord record) {
                    System.out.println("published " + record.getMessage());
                }
                @Override public void flush() {}
                @Override public void close() {
                    System.out.println("closed");
                }
            });
            logger.info("during shutdown");
        }));
        System.out.println("main done");
    }
}
