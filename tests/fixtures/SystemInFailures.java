import java.io.BufferedReader;
import java.io.IOError;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.util.Scanner;

/**
 * Reads a standard input that fails, twice in each way a program can, and prints what each read
 * gives. {@code HOOK} set to {@code set} registers a shutdown hook.
 */
public class SystemInFailures {
    public static void main(String[] args) {
        if ("set".equals(System.getenv("HOOK"))) {
            Runtime.getRuntime().addShutdownHook(new Thread(() -> System.out.println("hook")));
        }
        Scanner scanner = new Scanner(System.in);
        InputStreamReader reader = new InputStreamReader(System.in);
        BufferedReader lines = new BufferedReader(new InputStreamReader(System.in));
        attempt("read()", () -> System.in.read());
        attempt("read(byte[])", () -> System.in.read(new byte[4]));
        attempt("read(byte[], int, int)", () -> System.in.read(new byte[4], 1, 2));
        attempt("read of nothing", () -> System.in.read(new byte[4], 1, 0));
        attempt("readAllBytes", () -> System.in.readAllBytes().length);
        attempt("readNBytes", () -> System.in.readNBytes(4).length);
        attempt("skip", () -> System.in.skip(3));
        attempt("transferTo", () -> System.in.transferTo(OutputStream.nullOutputStream()));
        attempt("Scanner", () -> {
            boolean has = scanner.hasNextLine();
            IOException failure = scanner.ioException();
            return has + " " + (failure == null ? "none" : failure.getMessage());
        });
        attempt("InputStreamReader", () -> reader.read());
        attempt("BufferedReader", () -> lines.readLine());
        attempt("IO.readln", () -> IO.readln());
        attempt("console", () -> System.console());
    }

    interface Read {
        Object get() throws IOException;
    }

    private static void attempt(String way, Read read) {
        for (int i = 0; i < 2; i++) {
            try {
                System.out.println(way + " gave " + read.get());
            } catch (IOException e) {
                System.out.println(way + " threw " + e.getClass().getName() + ": " + e.getMessage());
            } catch (IOError e) {
                System.out.println(way + " error " + e.getCause().getClass().getName() + ": "
                        + e.getCause().getMessage());
            }
        }
    }
}
