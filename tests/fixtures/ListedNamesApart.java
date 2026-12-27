import java.io.File;
import java.io.IOException;
import java.util.Arrays;

/**
 * Names in the folder {@code args[0]}, on a volume that keeps them apart from their composed forms:
 * its Unicode tables are older than a letter or a mark in them. Every name listed is that of its
 * file. The last line tells whether an ordinary name is composed.
 */
public class ListedNamesApart {
    static final String ACUTE = Character.toString(0x301);

    static void probe(File folder, String stored, String composed) throws IOException {
        // Alone: what the composed name says is not there.
        File alone = new File(folder, "alone");
        alone.mkdirs();
        File file = new File(alone, stored);
        System.out.println(file.createNewFile() + " " + new File(alone, composed).exists());
        for (File listed : alone.listFiles()) {
            System.out.println("listed " + listed.getName().equals(stored) + " " + listed.exists());
        }
        File canonical = file.getCanonicalFile();
        System.out.println("canonical " + canonical.getName().equals(stored) + " " + canonical.exists());

        // Beside a file with the composed name, which is another one.
        File both = new File(folder, "both");
        both.mkdir();
        new File(both, stored).createNewFile();
        System.out.println("second " + new File(both, composed).createNewFile());
        String[] names = both.list();
        System.out.println(names.length + " names " + Arrays.asList(names).contains(stored) + " "
                + Arrays.asList(names).contains(composed));

        // As a folder on the way: mkdirs makes the canonical path.
        File parent = new File(folder, stored);
        File leaf = new File(parent, "sub/leaf");
        System.out.println("folder " + parent.mkdir() + " " + leaf.mkdirs() + " " + leaf.isDirectory() + " "
                + new File(folder, composed).exists());
    }

    public static void main(String[] args) throws IOException {
        File root = new File(args[0]);
        // A letter of Unicode 16.
        probe(new File(root, "letter"), Character.toString(0x105d2) + Character.toString(0x307),
                Character.toString(0x105c9));
        // A mark of Unicode 15 between a letter and its accent.
        String mark = Character.toString(0x11f41);
        probe(new File(root, "mark"), "e" + mark + ACUTE, Character.toString(0xe9) + mark);

        File ordinary = new File(root, "ordinary");
        ordinary.mkdir();
        new File(ordinary, "e" + ACUTE).createNewFile();
        System.out.println("composed " + ordinary.list()[0].equals(Character.toString(0xe9)));
    }
}
