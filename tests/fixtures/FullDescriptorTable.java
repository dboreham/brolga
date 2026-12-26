import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/** Closes standard output when no descriptor is free. Its number stays taken, so a later file never gets it. */
public class FullDescriptorTable {
    public static void main(String[] args) throws IOException {
        Path output = Path.of("/dev/fd/1");
        Path mine = Path.of("mine.txt");
        List<InputStream> held = new ArrayList<>();
        // Loads what the later calls need while descriptors are free.
        Files.exists(output);
        Files.writeString(mine, "warm\n");
        Files.readString(mine);
        try {
            while (true) {
                held.add(new FileInputStream("/dev/null"));
            }
        } catch (IOException e) {
            System.err.println("the table is full");
        }
        System.out.println("before the close");
        System.out.close();
        System.err.println("1 is taken: " + Files.exists(output));
        held.get(0).close();
        held.get(1).close();
        try (OutputStream out = new FileOutputStream(mine.toFile())) {
            out.write("mine\n".getBytes());
            System.out.println("after the close");
        }
        System.err.print(Files.readString(mine));
    }
}
