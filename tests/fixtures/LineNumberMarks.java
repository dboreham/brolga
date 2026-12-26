import java.io.IOException;
import java.io.LineNumberReader;
import java.io.StringReader;

/** When a LineNumberReader counts the end of input, with a mark at every place in short texts. */
public class LineNumberMarks {
    static final char[] ONE = new char[1];

    static boolean step(LineNumberReader reader, int how) throws IOException {
        return switch (how) {
            case 0 -> reader.read() >= 0;
            case 1 -> reader.read(ONE, 0, 1) >= 0;
            default -> reader.readLine() != null;
        };
    }

    static void drain(LineNumberReader reader, int how, StringBuilder out) throws IOException {
        while (step(reader, how)) {
            out.append(reader.getLineNumber());
        }
        out.append('|').append(reader.getLineNumber());
    }

    public static void main(String[] args) throws IOException {
        for (String text : new String[] {"", "a", "ab", "a\n", "a\r", "a\r\n", "a\nb", "\n", "a\n\n"}) {
            String name = text.replace("\n", "n").replace("\r", "r");
            // The mark after `marked` chars; the end is met one way, then again after reset another.
            for (int marked = 0; marked <= text.length(); marked++) {
                for (int first = 0; first < 3; first++) {
                    StringBuilder out = new StringBuilder(name + " mark " + marked + " by " + first);
                    for (int then = 0; then < 3; then++) {
                        LineNumberReader reader = new LineNumberReader(new StringReader(text));
                        for (int i = 0; i < marked; i++) {
                            reader.read(ONE, 0, 1);
                        }
                        reader.mark(100);
                        out.append("  ");
                        drain(reader, first, out);
                        reader.reset();
                        out.append(" R").append(reader.getLineNumber()).append(' ');
                        drain(reader, then, out);
                    }
                    System.out.println(out);
                }
            }
            // The end met before the mark.
            for (int first = 0; first < 3; first++) {
                LineNumberReader reader = new LineNumberReader(new StringReader(text));
                StringBuilder out = new StringBuilder(name + " after " + first + " ");
                drain(reader, first, out);
                reader.mark(100);
                drain(reader, (first + 1) % 3, out);
                reader.reset();
                drain(reader, (first + 2) % 3, out);
                System.out.println(out);
            }
        }
    }
}
