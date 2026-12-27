import java.io.File;
import java.io.IOException;

/**
 * Lists a folder whose file's name has a mark outside the BMP, and asks for the file by the name
 * listed and by the canonical one.
 */
public class ListedNamesExist {
    public static void main(String[] args) throws IOException {
        File folder = new File("folder");
        folder.mkdir();
        String name = "a" + Character.toString(0x11f00) + "\u0301";
        File created = new File(folder, name);
        System.out.println(created.createNewFile());
        for (File file : folder.listFiles()) {
            System.out.println(file.getName().equals(name) + " " + file.exists());
        }
        File canonical = created.getCanonicalFile();
        System.out.println(canonical.getName().equals(name) + " " + canonical.exists());
    }
}
