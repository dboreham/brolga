import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.HashSet;
import java.util.Set;

/** Uses File and Path without any URI, so the program links neither the parser nor its tables. */
public class UriUnused {
    public static void main(String[] args) throws IOException {
        File file = new File("out.txt");
        Path path = Paths.get("folder", "out.txt");
        Set<Object> seen = new HashSet<>();
        seen.add(file);
        seen.add(path);
        seen.add(file.toPath());
        System.out.println(seen.size() + " " + file + " " + path + " " + file.hashCode());
        System.out.println(file.exists() + " " + file.equals(path.toFile()));
        Files.createDirectories(Path.of("folder"));
        Files.writeString(path, "text");
        System.out.println(Files.readString(path) + " " + path.toFile().isFile());
        Object any = path;
        System.out.println(any.toString().compareTo(file.toString()) > 0);
    }
}
