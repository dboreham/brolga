import java.io.BufferedInputStream;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.MalformedInputException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * Skips on devices, the length {@code readString} reports for malformed UTF-8, and the file name
 * encoding's property.
 */
public class FileStreamDevices {
    static void skips(String name, InputStream in) throws IOException {
        StringBuilder line = new StringBuilder(name);
        for (long n : new long[] {0, 10, 20000, -1, -100}) {
            try {
                line.append(' ').append(n).append(':').append(in.skip(n));
            } catch (IOException e) {
                line.append(' ').append(n).append(':').append(e.getMessage());
            }
        }
        System.out.println(line);
    }

    public static void main(String[] args) throws IOException {
        for (String device : new String[] {
                "/dev/urandom", "/dev/zero", "/dev/null", "/dev/full", "/proc/uptime"}) {
            // macOS has no /proc and no /dev/full.
            if (!Files.exists(Path.of(device))) {
                System.out.println("no " + device);
                continue;
            }
            try (InputStream in = new FileInputStream(device)) {
                skips(device, in);
            }
            // A channel's stream stops at the size, which /proc gives as 0.
            if (!device.startsWith("/proc/")) {
                try (InputStream in = Files.newInputStream(Path.of(device))) {
                    skips("Files " + device, in);
                }
            }
            try (InputStream in = new BufferedInputStream(new FileInputStream(device))) {
                skips("buffered " + device, in);
            }
        }

        String[] leads = {"c2", "df", "e0", "e1", "ed", "ef", "f0", "f1", "f4", "f5", "f7", "c0",
            "80", "f8"};
        String[] tails = {"", "41", "80", "9f", "a0", "bf", "c0", "41 41", "80 41", "80 80",
            "a0 80", "41 41 41", "80 41 41", "80 80 41", "80 80 80", "90 80 80", "c0 80 80",
            "80 c0 80", "9f 41"};
        Path file = Files.createTempFile("malformed", ".txt");
        for (String lead : leads) {
            StringBuilder line = new StringBuilder(lead);
            for (String tail : tails) {
                String[] parts = ("61 " + lead + " " + tail).trim().split(" ");
                byte[] bytes = new byte[parts.length];
                for (int i = 0; i < bytes.length; i++) {
                    bytes[i] = (byte) Integer.parseInt(parts[i], 16);
                }
                Files.write(file, bytes);
                try {
                    Files.readString(file);
                    line.append(" ok");
                } catch (MalformedInputException e) {
                    line.append(' ').append(e.getInputLength());
                }
                try {
                    Files.readString(file, StandardCharsets.US_ASCII);
                    line.append("/ok");
                } catch (MalformedInputException e) {
                    line.append('/').append(e.getInputLength());
                }
            }
            System.out.println(line);
        }
        Files.delete(file);

        System.out.println(System.getProperty("sun.jnu.encoding")
                .equals(System.getProperty("native.encoding")));
    }
}
