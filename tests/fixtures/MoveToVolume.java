import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.BasicFileAttributes;
import java.time.Instant;

/**
 * Moves a file, replacing the target when {@code args} names a third word. Standard error tells why
 * a move failed, and what is at the target then.
 */
public class MoveToVolume {
    public static void main(String[] args) {
        Path source = Path.of(args[0]);
        Path target = Path.of(args[1]);
        try {
            if (args.length > 2) {
                Files.move(source, target, StandardCopyOption.REPLACE_EXISTING);
            } else {
                Files.move(source, target);
            }
            System.out.println("moved");
        } catch (IOException e) {
            System.out.println("failed");
            System.err.println(e);
            for (Throwable suppressed : e.getSuppressed()) {
                System.err.println("suppressed: " + suppressed);
            }
            describe(target);
        }
    }

    private static void describe(Path target) {
        Instant now = Instant.now();
        try {
            BasicFileAttributes found =
                    Files.readAttributes(target, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
            System.err.println("at the target: " + found.size() + " bytes, created " + found.creationTime()
                    + ", modified " + found.lastModifiedTime() + ", seen " + now);
        } catch (IOException e) {
            System.err.println("at the target: " + e);
        }
    }
}
