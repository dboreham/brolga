import java.io.FilterOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.logging.ConsoleHandler;
import java.util.logging.ErrorManager;
import java.util.logging.Formatter;
import java.util.logging.Handler;
import java.util.logging.LogRecord;
import java.util.logging.Logger;
import java.util.logging.StreamHandler;

/**
 * What logging does with its handlers as a program ends. {@code MODE} says how it ends: {@code
 * return}, {@code exit}, {@code uncaught}, {@code halt} or {@code signal}. With {@code fresh} the root logger is first used
 * by a handler's {@code close}. The program starts no thread and adds no hook; {@code
 * LoggingShutdownThreads} does both.
 */
public class LoggingShutdown {
    /** Standard output, which a handler's {@code close} leaves open. */
    static final class Open extends FilterOutputStream {
        Open() {
            super(System.out);
        }

        @Override
        public void write(byte[] bytes, int off, int len) throws IOException {
            out.write(bytes, off, len);
        }

        @Override
        public void close() throws IOException {
            flush();
        }
    }

    static class Lines extends Formatter {
        final String tag;

        Lines(String tag) {
            this.tag = tag;
        }

        @Override
        public String format(LogRecord record) {
            if (record.getMessage().equals("bad format")) {
                throw new IllegalStateException("format");
            }
            return tag + " " + record.getMessage() + "\n";
        }

        @Override
        public String getHead(Handler handler) {
            return tag + " head\n";
        }

        @Override
        public String getTail(Handler handler) {
            return tag + " tail\n";
        }
    }

    static final class Codes extends ErrorManager {
        final String tag;

        Codes(String tag) {
            this.tag = tag;
        }

        @Override
        public void error(String message, Exception failure, int code) {
            System.out.println(tag + " error " + code + " " + failure.getMessage());
        }
    }

    static class Traced extends Handler {
        final String name;
        final Runnable onClose;

        Traced(String name, Runnable onClose) {
            this.name = name;
            this.onClose = onClose;
        }

        @Override
        public void publish(LogRecord record) {
            if (isLoggable(record)) {
                System.out.println(name + " publish " + record.getMessage());
            }
        }

        @Override
        public void flush() {
            System.out.println(name + " flush");
        }

        @Override
        public void close() {
            System.out.println(name + " close");
            if (onClose != null) {
                onClose.run();
            }
        }
    }

    /** A memory handler as a program writes one: records wait until it is closed. */
    static final class Memory extends Handler {
        final List<LogRecord> waiting = new ArrayList<>();
        final Handler target;

        Memory(Handler target) {
            this.target = target;
        }

        @Override
        public void publish(LogRecord record) {
            if (isLoggable(record)) {
                waiting.add(record);
            }
        }

        @Override
        public void flush() {
            target.flush();
        }

        @Override
        public void close() {
            waiting.forEach(target::publish);
            target.close();
        }
    }

    static final class Custom extends Logger {
        Custom() {
            super("custom", null);
        }
    }

    /** Equal to every handler, which closing must not mistake for another one. */
    static final class Alike extends Traced {
        Alike(String name) {
            super(name, null);
        }

        @Override
        public boolean equals(Object other) {
            return other instanceof Handler;
        }

        @Override
        public int hashCode() {
            return 1;
        }
    }

    static final List<Logger> kept = new ArrayList<>();

    static Logger logger(String name) {
        Logger logger = Logger.getLogger(name);
        logger.setUseParentHandlers(false);
        kept.add(logger);
        return logger;
    }

    static StreamHandler stream(String tag, Formatter formatter) {
        StreamHandler handler = new StreamHandler(new Open(), formatter);
        handler.setErrorManager(new Codes(tag));
        return handler;
    }

    static void set() {
        Logger app = logger("app");
        app.addHandler(stream("plain", new Lines("plain")));
        app.addHandler(new Memory(stream("memory", new Lines("memory"))));

        StreamHandler filtered = stream("filtered", new Lines("filtered"));
        filtered.setFilter(record -> {
            if (record.getMessage().equals("bad filter")) {
                throw new IllegalStateException("filter");
            }
            return true;
        });
        app.addHandler(filtered);

        ConsoleHandler console = new ConsoleHandler();
        console.setFormatter(new Lines("console"));
        console.setErrorManager(new Codes("console"));
        app.addHandler(console);

        app.info("first");
        app.info("bad format");
        try {
            app.info("bad filter");
        } catch (IllegalStateException e) {
            System.out.println("caught " + e.getMessage());
        }
        app.info("second");

        Logger heads = logger("heads");
        heads.addHandler(stream("noHead", new Lines("noHead") {
            @Override
            public String getHead(Handler handler) {
                throw new IllegalStateException("head");
            }
        }));
        heads.addHandler(stream("noTail", new Lines("noTail") {
            @Override
            public String getTail(Handler handler) {
                throw new IllegalStateException("tail");
            }
        }));
        heads.info("lost");

        Logger failing = logger("failing");
        failing.addHandler(new Traced("exception", () -> {
            throw new IllegalStateException("close");
        }));
        failing.addHandler(new Traced("error", () -> {
            throw new AssertionError("close");
        }));
        failing.addHandler(new Traced("logs", () -> {
            Logger.getLogger("failing").info("from close");
            System.out.println("handlers " + Logger.getLogger("failing").getHandlers().length);
        }));
        failing.addHandler(new Traced("adds", () -> Logger.getLogger("failing")
                .addHandler(new Traced("added late", null))));
        failing.addHandler(new Traced("thread", () -> System.out.println(
                Thread.currentThread().getName() + " " + Thread.currentThread().isDaemon())));

        Logger shared = logger("shared");
        Traced twice = new Traced("twice", null);
        shared.addHandler(twice);
        shared.addHandler(twice);
        app.addHandler(twice);
        Traced removed = new Traced("removed", null);
        shared.addHandler(removed);
        shared.removeHandler(removed);
        shared.addHandler(new Alike("alike"));

        logger("app.child").addHandler(new Traced("child", null));
        Logger.getGlobal().addHandler(new Traced("global", null));
        Logger.getLogger("").addHandler(new Traced("root", null));

        Logger anonymous = Logger.getAnonymousLogger();
        anonymous.addHandler(new Traced("anonymous", null));
        kept.add(anonymous);
        Logger custom = new Custom();
        custom.addHandler(new Traced("custom", null));
        kept.add(custom);
        new Traced("unattached", null);
    }

    /** A close that logs to another logger reaches a root logger that nothing has used. */
    static void unusedRoot() {
        Logger quiet = Logger.getLogger("quiet");
        kept.add(quiet);
        quiet.addHandler(new Traced("quiet", () -> {
            Logger other = Logger.getLogger("other");
            other.info("during close");
            System.out.println("root handlers " + other.getParent().getHandlers().length);
        }));
    }

    public static void main(String[] args) throws Exception {
        String mode = System.getenv().getOrDefault("MODE", "return");
        if (mode.equals("fresh")) {
            unusedRoot();
            return;
        }
        set();
        System.out.println("main ends");
        switch (mode) {
            case "exit" -> System.exit(3);
            case "uncaught" -> throw new IllegalStateException("uncaught");
            case "halt" -> Runtime.getRuntime().halt(4);
            case "signal" -> {
                System.out.println("ready");
                Thread.sleep(60_000);
            }
            default -> { }
        }
    }
}
