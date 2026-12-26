// File APIs that are not here yet: URL conversion.
import java.io.File;

public class FileSystem {
    public static void main(String[] args) throws Exception {
        System.out.println(new File("data.bin").toURL());
    }
}
