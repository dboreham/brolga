import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.FileDescriptor;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.PushbackInputStream;
import java.io.PushbackReader;
import java.io.StringReader;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.TreeSet;
import java.util.function.Supplier;
import java.util.stream.Stream;

/**
 * Where these calls part from OpenJDK 25, each case by name. The status rows "Standard streams"
 * and "Streams" say what the JVM does instead.
 */
public class SmallSetDifferences {
    interface Call {
        Object run() throws Exception;
    }

    static void say(String name, Call call) {
        String result;
        try {
            result = String.valueOf(call.run());
        } catch (Exception | OutOfMemoryError e) {
            result = e.getClass().getSimpleName();
        }
        System.out.println(name + ": " + result);
    }

    /** Two chars held, then an unread of a negative length, and what is left to read. */
    static void pushbacks() throws IOException {
        for (int len : new int[] {-1, -5, Integer.MIN_VALUE}) {
            PushbackReader reader = new PushbackReader(new StringReader("XYZ"), 4);
            reader.unread('p');
            reader.unread('q');
            say("reader unread " + len, () -> {
                reader.unread(new char[1], 0, len);
                return "ok";
            });
            say("reader rest " + len, () -> {
                StringBuilder rest = new StringBuilder();
                for (int c = reader.read(); c >= 0; c = reader.read()) {
                    rest.append((char) c);
                }
                return rest;
            });
        }
        int[][] ranges = {{0, -1}, {-1, 0}, {3, 0}, {-1, 1}, {0, 9}, {0, Integer.MIN_VALUE}};
        for (int[] range : ranges) {
            PushbackInputStream in = new PushbackInputStream(new ByteArrayInputStream("XYZ".getBytes()), 4);
            in.unread('p');
            in.unread('q');
            String name = "stream unread " + range[0] + " " + range[1];
            say(name, () -> {
                in.unread(new byte[2], range[0], range[1]);
                return "ok";
            });
            say(name + " rest", () -> new String(in.readAllBytes()));
        }
    }

    /** A subclass that overrides read, closed. */
    static void subclass() throws IOException {
        File file = File.createTempFile("differences", ".txt");
        file.deleteOnExit();
        FileInputStream in = new FileInputStream(file) {
            @Override
            public int read(byte[] b, int off, int len) throws IOException {
                return super.read(b, off, len);
            }
        };
        in.close();
        for (Call call : List.<Call>of(() -> in.readNBytes(1), () -> in.readAllBytes())) {
            try {
                call.run();
            } catch (Exception e) {
                System.out.println("subclass closed: " + e.getMessage());
            }
        }
    }

    static void toArray(String name, Supplier<Stream<?>> source) {
        for (int extra : new int[] {-3, -1, 2}) {
            say(name + " " + extra, () -> source.get().toArray(n -> new Object[Math.max(0, n + extra)]).length);
        }
    }

    static List<String> abcd() {
        return List.of("a", "b", "c", "d");
    }

    /** Standard input closed through a file stream, then asked through System.in. */
    static void standardInput() throws IOException {
        new FileInputStream(FileDescriptor.in).close();
        say("closed descriptor System.in.available", () -> System.in.available());
        try {
            System.in.read();
        } catch (IOException e) {
            System.out.println("closed descriptor System.in.read: " + e.getMessage());
        }
    }

    public static void main(String[] args) throws IOException {
        if (args.length > 0) {
            System.in.close();
            System.out.println("after System.in.close valid: " + FileDescriptor.in.valid());
            return;
        }
        pushbacks();
        subclass();
        toArray("parallel list", () -> new ArrayList<>(abcd()).parallelStream());
        toArray("parallel hash set", () -> new HashSet<>(abcd()).parallelStream());
        toArray("parallel linked set", () -> new LinkedHashSet<>(abcd()).parallelStream());
        toArray("parallel tree set limit", () -> new TreeSet<>(abcd()).parallelStream().limit(3));
        toArray("parallel distinct", () -> abcd().stream().parallel().filter(x -> true).distinct());
        toArray("parallel distinct map", () -> abcd().stream().parallel().filter(x -> true).distinct().map(x -> x));
        toArray("parallel distinct sorted", () -> abcd().stream().parallel().filter(x -> true).distinct().sorted());
        standardInput();
    }
}
