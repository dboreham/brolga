import java.io.FileDescriptor;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

/** Closing System.in closes standard input for every stream on it, and no new file takes its place. */
public class StandardInputClosed {
    interface Action {
        Object run() throws IOException;
    }

    static void show(String label, Action action) {
        try {
            System.out.println(label + ": " + action.run());
        } catch (IOException e) {
            System.out.println(label + ": " + e.getMessage());
        }
    }

    public static void main(String[] args) throws IOException {
        System.in.close();
        show("close again", () -> {
            System.in.close();
            return "ok";
        });
        show("read", () -> System.in.read());
        show("read nothing", () -> System.in.read(new byte[0]));
        show("available", () -> System.in.available());
        show("skip", () -> System.in.skip(1));
        show("readAllBytes", () -> System.in.readAllBytes().length);
        show("descriptor valid", () -> FileDescriptor.in.valid());
        show("descriptor read", () -> new FileInputStream(FileDescriptor.in).read());
        Path file = Files.createTempFile("closed", ".txt");
        try {
            try (FileOutputStream out = new FileOutputStream(file.toFile())) {
                out.write('x');
            }
            try (FileInputStream in = new FileInputStream(file.toFile())) {
                show("new file", () -> in.read());
            }
        } finally {
            Files.delete(file);
        }
    }
}
