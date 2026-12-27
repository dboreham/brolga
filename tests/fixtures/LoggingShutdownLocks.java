import java.io.BufferedOutputStream;
import java.io.FileDescriptor;
import java.io.FileOutputStream;
import java.io.OutputStream;
import java.io.PrintStream;
import java.util.concurrent.CountDownLatch;
import java.util.logging.*;

/**
 * A program that ends while a lock is held. The words of MODE are what the handler writes to, what
 * is locked and how the program ends. These are the cases where the JVM does not wait for good.
 */
public class LoggingShutdownLocks {
    static final Formatter LINES = new Formatter() {
        @Override
        public String format(LogRecord r) {
            return r.getMessage() + "\n";
        }

        @Override
        public String getTail(Handler h) {
            return "tail\n";
        }
    };

    /** Reaches the registry and more while it is closed. */
    static final class Late extends Handler {
        final StringBuilder records = new StringBuilder();

        @Override
        public void publish(LogRecord r) {
            records.append(r.getMessage());
        }

        @Override
        public void flush() {
        }

        @Override
        public void close() {
            System.out.println(records + " closed");
            Logger.getLogger("late").info("x");
            Logger.getAnonymousLogger();
            Logger.getGlobal();
            System.out.println("done");
        }
    }

    public static void main(String[] args) throws Exception {
        String[] mode = System.getenv("MODE").split(" ");
        String target = mode[0];
        Logger logger = Logger.getLogger("app");
        logger.setUseParentHandlers(false);
        OutputStream raw = new FileOutputStream(FileDescriptor.out);
        Handler handler = switch (target) {
            case "out" -> new StreamHandler(System.out, LINES);
            case "buffered" -> new StreamHandler(new BufferedOutputStream(raw), LINES);
            case "printstream" -> new StreamHandler(new PrintStream(raw), LINES);
            case "custom" -> new Late();
            default -> throw new AssertionError(target);
        };
        logger.addHandler(handler);
        logger.info("buffered");
        Object lock = switch (mode[1]) {
            case "Logger.class" -> Logger.class;
            case "logger" -> logger;
            case "root" -> Logger.getLogger("");
            case "handler" -> handler;
            case "LogRecord.class" -> LogRecord.class;
            case "Runtime" -> Runtime.getRuntime();
            case "System.out" -> System.out;
            default -> throw new AssertionError(mode[1]);
        };
        switch (mode[2]) {
            case "exit" -> {
                synchronized (lock) {
                    System.exit(0);
                }
            }
            case "other" -> {
                CountDownLatch held = new CountDownLatch(1);
                Thread holder = new Thread(() -> {
                    synchronized (lock) {
                        held.countDown();
                        try {
                            Thread.sleep(100_000);
                        } catch (InterruptedException e) {
                            throw new AssertionError(e);
                        }
                    }
                });
                holder.start();
                held.await();
                System.exit(0);
            }
            case "hook" -> {
                Runtime.getRuntime().addShutdownHook(new Thread(() -> {
                    Logger hooked = Logger.getLogger("hooked");
                    hooked.addHandler(new StreamHandler(System.out, LINES));
                    System.out.println("hook done");
                }));
                synchronized (lock) {
                    System.exit(0);
                }
            }
            default -> throw new AssertionError(mode[2]);
        }
    }
}
