import java.io.BufferedInputStream;
import java.io.BufferedReader;
import java.io.FileInputStream;
import java.io.FileReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.PushbackInputStream;
import java.io.RandomAccessFile;
import java.nio.file.Files;
import java.nio.file.Path;

/** {@code available} and {@code ready} on files. The test makes the fifos `nio` and `fis`. */
public class FilesAvailable {
    interface Call {
        Object get() throws Exception;
    }

    static void show(String label, Call call) {
        try {
            System.out.println(label + " = " + call.get());
        } catch (Exception e) {
            System.out.println(label + " ! " + e.getClass().getName() + ": " + e.getMessage());
        }
    }

    static InputStream open(boolean nio, String path) throws IOException {
        return nio ? Files.newInputStream(Path.of(path)) : new FileInputStream(path);
    }

    static void length(String path, long length) throws IOException {
        try (RandomAccessFile file = new RandomAccessFile(path, "rw")) {
            file.setLength(length);
        }
    }

    static void file(boolean nio) throws Exception {
        Files.writeString(Path.of("f"), "0123456789");
        InputStream in = open(nio, "f");
        show("start", in::available);
        show("read", in::read);
        show("after read", in::available);
        show("skip", () -> in.skip(3));
        show("after skip", in::available);
        show("rest", () -> in.readAllBytes().length);
        show("at end", in::available);
        length("f", 2);
        // The JVM's stream from Files answers a negative number here.
        show("cut shorter", () -> Math.max(0, in.available()));
        length("f", 25);
        show("grew", in::available);
        in.close();
        show("closed", in::available);

        Files.writeString(Path.of("e"), "");
        try (InputStream empty = open(nio, "e")) {
            show("empty", empty::available);
        }
        for (String path : new String[] {"/dev/null", "/dev/zero", "/proc/self/status",
                "/sys/kernel/mm/transparent_hugepage/enabled"}) {
            if (Files.exists(Path.of(path))) {
                try (InputStream device = open(nio, path)) {
                    show(path, device::available);
                }
            }
        }
        for (long size : new long[] {3L << 30, (1L << 32) + 5}) {
            length("big", size);
            try (InputStream big = open(nio, "big")) {
                show("big", big::available);
                show("big skip", () -> big.skip(size - 7));
                show("big left", big::available);
            }
            try (BufferedInputStream big = new BufferedInputStream(open(nio, "big"))) {
                show("big buffered", big::available);
                show("big buffered read", big::read);
                show("big buffered after", big::available);
            }
            try (PushbackInputStream big = new PushbackInputStream(open(nio, "big"))) {
                big.unread(1);
                show("big pushed back", big::available);
            }
        }
    }

    static void fifo(boolean nio) throws Exception {
        String path = nio ? "nio" : "fis";
        try (RandomAccessFile writer = new RandomAccessFile(path, "rw");
                InputStream in = open(nio, path)) {
            show("fifo empty", in::available);
            writer.write(new byte[] {'a', 'b', 'c', 'd', 'e'});
            show("fifo waiting", in::available);
            show("fifo read", in::read);
            show("fifo after", in::available);
            show("fifo ready", () -> new InputStreamReader(in).ready());
        }
    }

    /** The sum that the two wrappers make with what the stream under them answers. */
    static void sums() throws Exception {
        for (int answer : new int[] {Integer.MIN_VALUE, -8, -1, 0, 7, Integer.MAX_VALUE - 1,
                Integer.MAX_VALUE}) {
            InputStream under = new InputStream() {
                @Override
                public int read() {
                    return 1;
                }

                @Override
                public int read(byte[] b, int off, int len) {
                    return Math.min(len, 4);
                }

                @Override
                public int available() {
                    return answer;
                }
            };
            BufferedInputStream buffered = new BufferedInputStream(under);
            show(answer + " buffered", buffered::available);
            buffered.read();
            show(answer + " buffered after read", buffered::available);
            PushbackInputStream pushback = new PushbackInputStream(under, 4);
            show(answer + " pushback", pushback::available);
            pushback.unread(1);
            show(answer + " pushed back", pushback::available);
        }
    }

    static void readers() throws Exception {
        Path path = Path.of("lines");
        Files.writeString(path, "ab\ncd\n");
        try (BufferedReader reader = Files.newBufferedReader(path)) {
            while (reader.ready()) {
                show("line", reader::readLine);
            }
            show("after the last line", reader::readLine);
            reader.close();
            show("closed", reader::ready);
        }
        try (BufferedReader reader = new BufferedReader(new FileReader("lines"))) {
            show("FileReader ready", reader::ready);
        }
        try (InputStream in = Files.newInputStream(path)) {
            int bytes = 0;
            while (in.available() > 0) {
                in.read();
                bytes++;
            }
            System.out.println("read while available = " + bytes);
        }
        try (BufferedInputStream in = new BufferedInputStream(Files.newInputStream(path))) {
            show("buffered", in::available);
            show("buffered read", in::read);
            show("buffered after", in::available);
        }
        Files.writeString(path, "");
        try (BufferedReader reader = Files.newBufferedReader(path)) {
            show("empty ready", reader::ready);
        }
    }

    public static void main(String[] args) throws Exception {
        for (boolean nio : new boolean[] {true, false}) {
            System.out.println(nio ? "Files.newInputStream" : "FileInputStream");
            file(nio);
            fifo(nio);
        }
        readers();
        sums();
    }
}
