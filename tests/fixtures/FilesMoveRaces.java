import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.FileSystemException;
import java.nio.file.CopyOption;
import java.nio.file.DirectoryNotEmptyException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;

/**
 * Moves that something outside the program interrupts. Each mode prints {@code ready} first.
 *
 * <ul>
 *   <li>{@code across <source> <target> [REPLACE_EXISTING]} moves a file or folder and prints
 *       {@code moved} or why the move failed.
 *   <li>{@code copy <source> <target> <options>...} is {@code across} for a copy.
 *   <li>{@code stream <source> <target> [closes|fails|keeps]} is {@code across} for a copy from a
 *       stream over an existing target. The last argument asks for an {@link Unusual} stream.
 *   <li>{@code swap <folder>} replaces a folder with a file and the file with a folder, until it
 *       is stopped.
 *   <li>{@code swap-hook <folder>} is {@code swap}, with a shutdown hook that says whether the
 *       target exists.
 *   <li>{@code swap-across <folder> <other folder>} moves a file over an existing target on
 *       another file system, until it is stopped.
 * </ul>
 */
public class FilesMoveRaces {
    public static void main(String[] args) throws IOException {
        switch (args[0]) {
            case "across" -> across(Path.of(args[1]), Path.of(args[2]), args.length > 3);
            case "copy" -> copy(args);
            case "stream" -> {
                if (args.length > 3) {
                    unusual(Path.of(args[1]), Path.of(args[2]), args[3]);
                } else {
                    stream(Path.of(args[1]), Path.of(args[2]));
                }
            }
            case "swap" -> swap(Path.of(args[1]));
            case "swap-hook" -> {
                Path target = Path.of(args[1]).resolve("t");
                Runtime.getRuntime().addShutdownHook(new Thread(() -> {
                    System.out.println(Files.exists(target) ? "target present" : "target missing");
                    System.out.flush();
                }));
                swap(Path.of(args[1]));
            }
            case "swap-across" -> swapAcross(Path.of(args[1]), Path.of(args[2]));
            default -> throw new AssertionError(args[0]);
        }
    }

    static void across(Path source, Path target, boolean replace) throws IOException {
        report("moved", () -> {
            if (replace) {
                Files.move(source, target, StandardCopyOption.REPLACE_EXISTING);
            } else {
                Files.move(source, target);
            }
        });
    }

    static void copy(String[] args) throws IOException {
        CopyOption[] options = new CopyOption[args.length - 3];
        for (int i = 0; i < options.length; i++) {
            options[i] = args[i + 3].equals("NOFOLLOW_LINKS")
                    ? LinkOption.NOFOLLOW_LINKS : StandardCopyOption.valueOf(args[i + 3]);
        }
        report("copied", () -> Files.copy(Path.of(args[1]), Path.of(args[2]), options));
    }

    static void stream(Path source, Path target) throws IOException {
        report("copied", () -> {
            try (InputStream in = Files.newInputStream(source)) {
                Files.copy(in, target, StandardCopyOption.REPLACE_EXISTING);
            }
        });
    }

    /**
     * A stream that writes one byte to what it is handed and then, by {@code kind}: closes it and
     * opens a file, which can get the descriptor it had; fails; or keeps it.
     */
    private static final class Unusual extends InputStream {
        private final Path source;
        private final String kind;
        private InputStream opened;
        private OutputStream kept;

        Unusual(Path source, String kind) {
            this.source = source;
            this.kind = kind;
        }

        @Override
        public int read() {
            throw new AssertionError("transferTo does the reading");
        }

        @Override
        public long transferTo(OutputStream out) throws IOException {
            out.write('S');
            switch (kind) {
                case "closes" -> {
                    out.close();
                    opened = Files.newInputStream(source);
                }
                case "fails" -> throw new FileSystemException("stream", null, "cut short");
                case "keeps" -> kept = out;
                default -> throw new AssertionError(kind);
            }
            return 1;
        }
    }

    /** {@link #stream} from an {@link Unusual} stream, and then what became of what it held. */
    static void unusual(Path source, Path target, String kind) throws IOException {
        Unusual in = new Unusual(source, kind);
        report("copied", () -> Files.copy(in, target, StandardCopyOption.REPLACE_EXISTING));
        if (in.opened != null) {
            System.out.println("its file reads " + in.opened.read());
        }
        if (in.kept != null) {
            try {
                in.kept.write('L');
                System.out.println("a late write went through");
            } catch (IOException refused) {
                System.out.println("a late write was refused");
            }
        }
    }

    private interface Operation {
        void run() throws IOException;
    }

    private static void report(String done, Operation operation) throws IOException {
        ready();
        try {
            operation.run();
            System.out.println(done);
        } catch (FileSystemException e) {
            System.out.println("threw " + e.getReason());
            if (e.getFile().contains(".brolga-tmp-")) {
                System.out.println("at " + e.getFile());
            }
            for (Throwable suppressed : e.getSuppressed()) {
                // A source that is gone is a cause and names no place where a file was left.
                if (suppressed instanceof FileSystemException path && !(path instanceof NoSuchFileException)) {
                    System.out.println("suppressed-file " + path.getFile());
                    System.out.println("suppressed-other " + path.getOtherFile());
                }
            }
        }
    }

    static void swap(Path folder) throws IOException {
        Path target = folder.resolve("t");
        Path next = folder.resolve("s");
        Files.createDirectory(target);
        ready();
        while (true) {
            Files.write(next, new byte[] {1});
            Files.move(next, target, StandardCopyOption.REPLACE_EXISTING);
            Files.createDirectory(next);
            Files.move(next, target, StandardCopyOption.REPLACE_EXISTING);
        }
    }

    static void swapAcross(Path folder, Path other) throws IOException {
        Path source = folder.resolve("s");
        Path target = other.resolve("t");
        Files.writeString(target, "old");
        ready();
        while (true) {
            Files.writeString(source, "new");
            Files.move(source, target, StandardCopyOption.REPLACE_EXISTING);
        }
    }

    static void ready() {
        System.out.println("ready");
        System.out.flush();
    }
}
