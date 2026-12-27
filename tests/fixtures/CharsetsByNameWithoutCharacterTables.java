import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;

/** Looks charsets up by name, in a program that maps no case. */
public class CharsetsByNameWithoutCharacterTables {
    public static void main(String[] args) throws IOException {
        String name = args.length == 0 ? "Utf-8" : args[0];
        byte[] bytes = "abc".getBytes(name);
        System.out.println(new String(bytes, name));
        System.out.println(Charset.forName(name) + " " + Charset.isSupported("latin1"));
        System.out.println(Charset.forName("no such", StandardCharsets.US_ASCII));
        System.out.println(Charset.defaultCharset());
        System.out.println(new InputStreamReader(new ByteArrayInputStream(bytes), name).read());
        var out = new ByteArrayOutputStream();
        try (var writer = new OutputStreamWriter(out, name)) {
            writer.write("d");
        }
        System.out.println(out.toString(name));
        System.out.println(IO.readln());
    }
}
