import java.io.IOException;
import java.nio.file.*;
import java.nio.file.attribute.*;
import java.time.Instant;

/**
 * What OpenJDK 25 does on macOS with times near their limits, hard links and file stores. The rest of
 * #548 is in the fixtures FileTimesSet548, RealNames548 and FileStore412, which run on the JVM too.
 *
 * <p>Found with it: the creation time is stored in whole seconds, rounded down, and set last; one and two
 * nanoseconds before 1970 mean "now" and "leave it"; a time outside the range of a long in nanoseconds is
 * held at its end; toRealPath(NOFOLLOW_LINKS) gives the first name that the folder lists for the file, which
 * can be another hard link; a store prints as "mount (device)", and two are equal when both are the same.
 *
 * <p>Run: java tests/probes/MacFileTimes.java [path on another volume]...
 */
public class MacFileTimes {
    interface Step {
        Object run() throws Exception;
    }

    static void show(String label, Step step) {
        try {
            System.out.println(label + " -> " + step.run());
        } catch (Exception e) {
            System.out.println(label + " !! " + e);
        }
    }

    public static void main(String[] args) throws IOException {
        Path folder = Files.createTempDirectory("times").toRealPath();
        Path file = folder.resolve("file");
        for (String time : new String[] {"1969-12-31T23:59:59.999999999Z", "1969-12-31T23:59:59.999999998Z",
                "1969-12-31T23:59:59.999999997Z", "1960-01-01T00:00:00.25Z", "1677-09-21T00:12:44Z",
                "1677-09-21T00:12:43.9Z", "0001-01-01T00:00:00Z", "2300-01-01T00:00:00Z"}) {
            for (String name : new String[] {"creationTime", "lastModifiedTime"}) {
                show(name + " " + time, () -> {
                    Files.deleteIfExists(file);
                    Files.createFile(file);
                    Files.setAttribute(file, name, FileTime.from(Instant.parse(time)));
                    BasicFileAttributes a = Files.readAttributes(file, BasicFileAttributes.class);
                    return "created " + a.creationTime() + ", modified " + a.lastModifiedTime();
                });
            }
        }
        Files.delete(file);

        String[] names = {"Zeta", "Beta", "Alpha", "Mid"};
        Files.createFile(folder.resolve(names[0]));
        for (int i = 1; i < names.length; i++) {
            Files.createLink(folder.resolve(names[i]), folder.resolve(names[0]));
        }
        for (String name : names) {
            show("hard link " + name, () -> folder.resolve(name).toRealPath(LinkOption.NOFOLLOW_LINKS).getFileName());
            Files.delete(folder.resolve(name));
        }
        Files.delete(folder);

        String[] places = {"/", "/tmp", "/System/Volumes/Data", "/dev/null", "/USERS"};
        FileStore first = Files.getFileStore(Path.of("/tmp"));
        for (String[] each : new String[][] {places, args}) {
            for (String place : each) {
                show("store of " + place, () -> {
                    FileStore store = Files.getFileStore(Path.of(place));
                    return store + ", " + store.type() + ", read only " + store.isReadOnly() + ", as /tmp's "
                            + store.equals(first);
                });
                show("name of " + place, () -> Path.of(place).toRealPath(LinkOption.NOFOLLOW_LINKS));
            }
        }
    }
}
