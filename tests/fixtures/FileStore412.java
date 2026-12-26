import java.nio.file.FileStore;
import java.nio.file.Files;
import java.nio.file.Path;

public class FileStore412 {
    public static void main(String[] args) throws Exception {
        Path dir = Files.createTempDirectory("file-store-");
        Path file = Files.writeString(dir.resolve("file"), "data");
        FileStore store = Files.getFileStore(file);
        System.out.println("store=" + store);
        System.out.println("name=" + store.name());
        System.out.println("type=" + store.type());
        System.out.println("readOnly=" + store.isReadOnly());
        System.out.println("usable=" + (store.getUsableSpace() > 0));
        System.out.println("same=" + store.name().equals(Files.getFileStore(dir).name()));
        try {
            Files.getFileStore(dir.resolve("missing"));
        } catch (Exception e) {
            System.out.println("missing=" + e.getClass().getSimpleName() + ":"
                    + e.getMessage().replace(dir.toString(), "<dir>"));
        }
        for (String place : new String[] {"/", "/dev", "/dev/null"}) {
            FileStore other = Files.getFileStore(Path.of(place));
            System.out.println(place + "=" + other + " " + other.type() + " " + other.isReadOnly());
            FileStore again = Files.getFileStore(Path.of(place));
            System.out.println("equal: " + other.equals(again) + " " + (other.hashCode() == again.hashCode())
                    + ", to the first: " + other.equals(store) + ", to null: " + other.equals(null));
        }
        Files.delete(file);
        Files.delete(dir);
    }
}
