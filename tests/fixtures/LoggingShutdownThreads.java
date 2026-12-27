import java.util.logging.Handler;
import java.util.logging.LogRecord;
import java.util.logging.Logger;

/**
 * Logging's handlers close beside the shutdown hooks of a program with threads: a hook that is
 * still running afterwards finds no handler, the root logger's included.
 */
public class LoggingShutdownThreads {
    static final Logger LOG = Logger.getLogger("app");

    public static void main(String[] args) throws InterruptedException {
        LOG.addHandler(new Handler() {
            @Override
            public void publish(LogRecord record) {
                System.out.println("published " + record.getMessage());
            }

            @Override
            public void flush() {
            }

            @Override
            public void close() {
                System.out.println("closed");
            }
        });
        LOG.setUseParentHandlers(false);
        Thread other = new Thread(() -> LOG.info("from a thread"));
        other.start();
        other.join();
        LOG.setUseParentHandlers(true);
        Runtime.getRuntime().addShutdownHook(new Thread(() -> {
            try {
                Thread.sleep(500);
            } catch (InterruptedException e) {
                throw new AssertionError(e);
            }
            LOG.info("from a hook");
            System.out.println("handlers " + LOG.getHandlers().length + " "
                    + Logger.getLogger("").getHandlers().length);
        }));
        System.out.println("main ends");
    }
}
