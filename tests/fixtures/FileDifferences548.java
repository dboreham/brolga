import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.time.Instant;

/**
 * Where the library leaves the JVM on macOS on purpose. The last two nanoseconds before 1970 have the
 * numbers that mean "now" and "leave it" to the system call: a file gets the time asked for, or 1970 on
 * Linux, as on the JVM there. And a file with two names keeps the one it was asked by, where the JVM can
 * answer with the other.
 */
public class FileDifferences548 {
    public static void main(String[] args) throws Exception {
        for (int before = 1; before <= 3; before++) {
            Path file = Files.createTempFile("times", null);
            FileTime asked = FileTime.from(Instant.EPOCH.minusNanos(before));
            Files.setLastModifiedTime(file, asked);
            FileTime got = Files.getLastModifiedTime(file);
            FileTime wanted = System.getProperty("os.name").equals("Linux") ? FileTime.fromMillis(0) : asked;
            System.out.println(got.equals(wanted) ? "ok" : before + " ns before 1970 gave " + got);
            Files.delete(file);
        }

        Path folder = Files.createTempDirectory("names");
        String[] names = {"Zeta", "Beta", "Alpha", "Mid"};
        Files.createFile(folder.resolve(names[0]));
        for (int i = 1; i < names.length; i++) {
            Files.createLink(folder.resolve(names[i]), folder.resolve(names[0]));
        }
        for (String name : names) {
            System.out.println(folder.resolve(name).toRealPath(LinkOption.NOFOLLOW_LINKS).getFileName());
        }
        for (String name : names) {
            Files.delete(folder.resolve(name));
        }
        Files.delete(folder);
    }
}
