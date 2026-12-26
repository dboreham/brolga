import java.io.Console;
import java.io.IOError;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * Makes one console call for each argument, each once the file {@code go<step>} is in the folder
 * that {@code GO} names, and prints what it gives on standard error. {@code HOOK} set to
 * {@code set} registers a shutdown hook.
 */
public class ConsoleFailedReads {
    public static void main(String[] args) throws InterruptedException {
        if ("set".equals(System.getenv("HOOK"))) {
            Runtime.getRuntime().addShutdownHook(new Thread(() -> {}));
        }
        Console console = System.console();
        for (int step = 0; step < args.length; step++) {
            while (!Files.exists(Path.of(System.getenv("GO"), "go" + step))) {
                Thread.sleep(5);
            }
            String call = args[step];
            try {
                String got = switch (call) {
                    case "line" -> show(console.readLine());
                    case "password" -> {
                        char[] typed = console.readPassword();
                        yield show(typed == null ? null : new String(typed));
                    }
                    case "read" -> String.valueOf(console.reader().read());
                    case "chars" -> {
                        char[] chars = new char[16];
                        int n = console.reader().read(chars);
                        yield n < 0 ? "end" : show(new String(chars, 0, n));
                    }
                    case "two" -> {
                        char[] chars = new char[2];
                        int n = console.reader().read(chars);
                        yield n < 0 ? "end" : show(new String(chars, 0, n));
                    }
                    case "close" -> {
                        console.reader().close();
                        yield "ok";
                    }
                    case "mark" -> {
                        console.reader().mark(100);
                        yield "ok";
                    }
                    case "reset" -> {
                        console.reader().reset();
                        yield "ok";
                    }
                    case "wclose" -> {
                        console.writer().close();
                        yield "ok";
                    }
                    case "print" -> {
                        console.writer().print("printed");
                        yield String.valueOf(console.writer().checkError());
                    }
                    default -> throw new IllegalArgumentException(call);
                };
                System.err.println(call + " " + got);
            } catch (IOError e) {
                System.err.println(call + " error " + e.getCause().getMessage());
            } catch (IOException e) {
                System.err.println(call + " failed " + e.getMessage());
            }
        }
    }

    private static String show(String text) {
        if (text == null) {
            return "null";
        }
        StringBuilder shown = new StringBuilder("\"");
        for (char c : text.toCharArray()) {
            shown.append(c >= ' ' && c < 127 ? String.valueOf(c) : "<" + (int) c + ">");
        }
        return shown.append('"').toString();
    }
}
