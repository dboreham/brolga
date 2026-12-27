import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.Charset;

/** The charsets that {@code file.encoding} and {@code stdin.encoding} select. */
public class CharsetProperties {
    public static void main(String[] args) throws IOException {
        System.out.println(System.getProperty("file.encoding").length() + " " + Charset.defaultCharset());
        System.setIn(new ByteArrayInputStream(new byte[] {(byte) 0xC3, (byte) 0xA9, '\n'}));
        String line = IO.readln();
        line.chars().forEach(c -> System.out.print(c + " "));
        System.out.println();
    }
}
