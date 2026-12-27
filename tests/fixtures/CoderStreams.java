import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.io.PrintStream;
import java.io.Writer;
import java.nio.charset.Charset;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.Scanner;

/**
 * The readers and writers that go through the charset coders, with input that arrives in pieces
 * and output written in pieces, so that runs of ASCII and longer sequences meet every buffer's end.
 */
public class CoderStreams {
    static final String[] NAMES = { "UTF-8", "US-ASCII", "ISO-8859-1", "ISO-8859-15" };
    static final String[] PIECES = {
        "plain words, 0123456789;", "a", "\n", "\r\n", "\u00E9", "\u20AC\u0152", "\u03B1\u03B2\u03B3", "\u4E2D\u6587",
        "\uD83D\uDE00", "\uD83D", "\uDE00", "\0\u007F\u0080\u00FF",
    };

    static long hash(CharSequence text) {
        long hash = text.length();
        for (int i = 0; i < text.length(); i++) {
            hash = hash * 1_000_003 + text.charAt(i);
        }
        return hash;
    }

    static String text(int seed, int length) {
        var text = new StringBuilder();
        int state = seed;
        while (text.length() < length) {
            state = state * 1_103_515_245 + 12_345;
            int choice = (state >>> 16) % (PIECES.length + 6);
            text.append(PIECES[choice < PIECES.length ? choice : 0]);
        }
        return text.toString();
    }

    /** Gives at most {@code piece} bytes a read, and says nothing is ready. */
    static InputStream inPieces(byte[] bytes, int piece) {
        return new FilterInputStream(new ByteArrayInputStream(bytes)) {
            @Override
            public int read(byte[] into, int off, int len) throws IOException {
                return super.read(into, off, Math.min(len, piece));
            }
        };
    }

    static void reads(Charset charset, byte[] bytes) throws IOException {
        for (int piece : new int[] { 1, 2, 3, 5, 15, 16, 17, 4096, 8191, 8192, 100_000 }) {
            var reader = new InputStreamReader(inPieces(bytes, piece), charset);
            var all = new StringBuilder();
            char[] into = new char[9000];
            int[] sizes = { 1, 2, 7, 16, 8192, 9000, 3 };
            for (int i = 0, n; (n = reader.read(into, i % 5, Math.min(sizes[i % sizes.length], 9000 - i % 5))) >= 0; i++) {
                all.append(into, i % 5, n);
            }
            System.out.println(piece + " " + all.length() + " " + hash(all));
        }
        var lines = new BufferedReader(new InputStreamReader(inPieces(bytes, 700), charset));
        System.out.println(hash(String.join("|", lines.lines().toList())));
        var scanner = new Scanner(new ByteArrayInputStream(bytes), charset);
        long sum = 0;
        while (scanner.hasNextLine()) {
            sum = sum * 31 + hash(scanner.nextLine());
        }
        System.out.println(sum);
    }

    static void report(ByteArrayOutputStream bytes) {
        System.out.println(bytes.size() + " " + Arrays.hashCode(bytes.toByteArray()));
        bytes.reset();
    }

    static void writes(Charset charset, String text) throws IOException {
        var bytes = new ByteArrayOutputStream();
        char[] chars = text.toCharArray();
        for (int piece : new int[] { 1, 2, 3, 15, 16, 17, 511, 512, 513, 8191, 8192, 100_000 }) {
            Writer writer = new OutputStreamWriter(bytes, charset);
            for (int at = 0; at < chars.length; at += piece) {
                writer.write(chars, at, Math.min(piece, chars.length - at));
            }
            writer.close();
            report(bytes);
            writer = new OutputStreamWriter(bytes, charset);
            for (int at = 0; at < text.length(); at += piece) {
                writer.write(text, at, Math.min(piece, text.length() - at));
            }
            writer.close();
            report(bytes);
            var print = new PrintStream(bytes, false, charset);
            for (int at = 0; at < chars.length; at += piece) {
                if (at % 2 == 0) {
                    print.print(text.substring(at, Math.min(at + piece, text.length())));
                } else {
                    print.print(Arrays.copyOfRange(chars, at, Math.min(at + piece, chars.length)));
                }
            }
            print.close();
            report(bytes);
        }
        var buffered = new BufferedWriter(new OutputStreamWriter(bytes, charset), 37);
        for (char c : chars) {
            buffered.write(c);
        }
        buffered.close();
        report(bytes);
    }

    static void files(Charset charset, String text) throws IOException {
        var path = Files.createTempFile("coders", ".txt");
        try {
            // A newBufferedWriter reports what it cannot encode, so give it what it can.
            String encodable = new String(text.getBytes(charset), charset);
            try (var writer = Files.newBufferedWriter(path, charset)) {
                writer.write(encodable);
            }
            System.out.println(Files.size(path) + " " + Arrays.hashCode(Files.readAllBytes(path)));
            try (var reader = Files.newBufferedReader(path, charset)) {
                System.out.println(hash(String.join("|", reader.lines().toList())));
            }
            try (var writer = Files.newBufferedWriter(path, charset)) {
                writer.write("before \uD800 after");
            } catch (IOException e) {
                System.out.println(e);
            }
            System.out.println(Files.size(path));
            Files.write(path, new byte[] { 'o', 'k', ' ', (byte) 0xFF, ' ', 'o', 'k' });
            try (var reader = Files.newBufferedReader(path, charset)) {
                System.out.println(hash(reader.readLine()));
            } catch (IOException e) {
                System.out.println(e);
            }
        } finally {
            Files.delete(path);
        }
    }

    public static void main(String[] args) throws IOException {
        // Collecting at every allocation is slow, so a stressed run takes shorter text.
        int length = System.getenv("JRT_GC_STRESS") == null ? 30_000 : 1_500;
        for (String name : NAMES) {
            System.out.println(name);
            var charset = Charset.forName(name);
            String text = text(name.length(), length);
            byte[] bytes = text.getBytes(charset);
            reads(charset, bytes);
            // Malformed input for UTF-8 and US-ASCII, at places a run of ASCII leads up to.
            byte[] broken = bytes.clone();
            for (int at = 40; at < broken.length; at += 97) {
                broken[at] = (byte) (0x80 + at % 128);
            }
            reads(charset, broken);
            writes(charset, text);
            files(charset, text);
        }
    }
}
