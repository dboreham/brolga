import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.CopyOption;
import java.nio.file.FileSystemException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.Comparator;
import java.util.stream.Stream;

/**
 * {@code Files.copy} from a stream: what it refuses first, what it calls on the stream and the
 * options, what it leaves at the target and what it returns.
 */
public class FilesCopyStream {
    static final CopyOption REPLACE = StandardCopyOption.REPLACE_EXISTING;
    static final String[] KINDS = {"none", "file", "readonly", "empty", "full", "link", "dangling", "folderlink"};

    static final StringBuilder CALLS = new StringBuilder();
    static Path root;
    static int folders;

    static final class Boom extends Error {
        Boom() {
            super("boom");
        }
    }

    /** Gives the bytes of {@code parts}, one part a call, and then ends or throws. */
    static class Parts extends InputStream {
        private final String[] parts;
        private final Throwable end;
        private int next;

        Parts(Throwable end, String... parts) {
            this.end = end;
            this.parts = parts;
        }

        @Override
        public int read() {
            throw new AssertionError("read in blocks");
        }

        @Override
        public int read(byte[] b, int off, int len) throws IOException {
            CALLS.append(" read");
            if (next < parts.length) {
                byte[] part = parts[next++].getBytes();
                System.arraycopy(part, 0, b, off, part.length);
                return part.length;
            }
            if (end instanceof IOException failure) {
                throw failure;
            }
            if (end instanceof RuntimeException failure) {
                throw failure;
            }
            if (end instanceof Error failure) {
                throw failure;
            }
            return -1;
        }

        @Override
        public long transferTo(OutputStream out) throws IOException {
            CALLS.append(" transferTo");
            return super.transferTo(out);
        }

        @Override
        public int available() {
            CALLS.append(" available");
            return 0;
        }

        @Override
        public long skip(long n) {
            CALLS.append(" skip");
            return 0;
        }

        @Override
        public void close() {
            CALLS.append(" close");
        }
    }

    interface Body {
        long transferTo(OutputStream out) throws IOException;
    }

    /** A stream with its own {@code transferTo}. */
    static InputStream own(Body body) {
        return new InputStream() {
            @Override
            public int read() {
                throw new AssertionError("not read");
            }

            @Override
            public long transferTo(OutputStream out) throws IOException {
                return body.transferTo(out);
            }
        };
    }

    static CopyOption custom(String name) {
        return new CopyOption() {
            @Override
            public String toString() {
                CALLS.append(' ').append(name).append(".toString");
                return name;
            }

            @Override
            public boolean equals(Object other) {
                CALLS.append(' ').append(name).append(".equals");
                return super.equals(other);
            }

            @Override
            public int hashCode() {
                CALLS.append(' ').append(name).append(".hashCode");
                return super.hashCode();
            }
        };
    }

    /** A new folder whose {@code t} is of {@code kind}, beside a file {@code o} and a folder {@code d}. */
    static Path target(String kind) throws IOException {
        Path folder = Files.createDirectory(root.resolve("c" + folders++));
        Files.writeString(folder.resolve("o"), "O");
        Files.createDirectory(folder.resolve("d"));
        Path target = folder.resolve("t");
        switch (kind) {
            case "none" -> { }
            case "file" -> Files.writeString(target, "OLD");
            case "readonly" -> {
                Files.writeString(target, "OLD");
                Files.setPosixFilePermissions(target, PosixFilePermissions.fromString("r--------"));
            }
            case "empty" -> Files.createDirectory(target);
            case "full" -> Files.writeString(Files.createDirectory(target).resolve("f"), "F");
            case "link" -> Files.createSymbolicLink(target, Path.of("o"));
            case "dangling" -> Files.createSymbolicLink(target, Path.of("nowhere"));
            case "folderlink" -> Files.createSymbolicLink(target, Path.of("d"));
            default -> throw new AssertionError(kind);
        }
        return target;
    }

    static String at(Path path) throws IOException {
        if (Files.isSymbolicLink(path)) {
            return "link to " + Files.readSymbolicLink(path);
        }
        if (Files.isDirectory(path)) {
            return "folder";
        }
        if (!Files.exists(path)) {
            return "nothing";
        }
        return "file " + Files.readString(path) + " "
                + PosixFilePermissions.toString(Files.getPosixFilePermissions(path));
    }

    static long entries(Path folder) throws IOException {
        try (Stream<Path> found = Files.list(folder)) {
            return found.count();
        }
    }

    interface Copy {
        long into(Path target) throws IOException;
    }

    static void report(String what, String kind, Copy copy) throws IOException {
        Path target = target(kind);
        CALLS.setLength(0);
        String result;
        try {
            result = "copied " + copy.into(target);
        } catch (NullPointerException e) {
            result = "NullPointerException";
        } catch (IOException | RuntimeException | Boom e) {
            result = e.getClass().getName() + ": " + String.valueOf(e.getMessage()).replace(root.toString(), "");
            if (e.getSuppressed().length > 0) {
                result += " with " + e.getSuppressed().length + " suppressed";
            }
        }
        System.out.println(what + " over " + kind + " -> " + result + "; calls" + CALLS
                + "; then " + at(target) + ", o " + at(target.resolveSibling("o"))
                + ", " + entries(target.getParent()) + " entries");
    }

    static void arguments() throws IOException {
        for (String kind : new String[] {"none", "file"}) {
            report("null stream", kind, t -> Files.copy((InputStream) null, t));
            report("null stream and array", kind, t -> Files.copy((InputStream) null, t, (CopyOption[]) null));
            report("null stream, unknown option", kind, t -> Files.copy((InputStream) null, t, custom("X")));
            report("null target", kind, t -> Files.copy(new Parts(null, "ab"), (Path) null, REPLACE));
            report("null target, unknown option", kind,
                    t -> Files.copy(new Parts(null, "ab"), (Path) null, custom("X")));
            report("null target, null option", kind,
                    t -> Files.copy(new Parts(null, "ab"), (Path) null, (CopyOption) null));
            report("null array", kind, t -> Files.copy(new Parts(null, "ab"), t, (CopyOption[]) null));
            CopyOption[][] lists = {
                {null},
                {REPLACE, null},
                {null, custom("X")},
                {custom("X"), null},
                {custom("X"), custom("Y")},
                {REPLACE, custom("X")},
                {custom("X"), StandardCopyOption.ATOMIC_MOVE},
                {StandardCopyOption.ATOMIC_MOVE},
                {StandardCopyOption.COPY_ATTRIBUTES},
                {LinkOption.NOFOLLOW_LINKS},
                {REPLACE, StandardCopyOption.COPY_ATTRIBUTES},
                {StandardCopyOption.ATOMIC_MOVE, null},
                {custom(null)},
                {REPLACE, REPLACE},
            };
            for (int i = 0; i < lists.length; i++) {
                CopyOption[] options = lists[i];
                report("options " + i, kind, t -> {
                    try {
                        return Files.copy(new Parts(null, "ab"), t, options);
                    } catch (NullPointerException e) {
                        System.out.println("  " + e.getMessage());
                        throw e;
                    }
                });
            }
        }
    }

    static void targets() throws IOException {
        for (String kind : KINDS) {
            report("plain", kind, t -> Files.copy(new Parts(null, "ab", "cd"), t));
            report("replace", kind, t -> Files.copy(new Parts(null, "ab", "cd"), t, REPLACE));
        }
        report("nothing to read", "none", t -> Files.copy(new Parts(null), t));
        report("nothing to read", "file", t -> Files.copy(new Parts(null), t, REPLACE));
        report("empty reads", "none", t -> Files.copy(new Parts(null, "a", "", "", "b"), t));
        report("empty reads", "file", t -> Files.copy(new Parts(null, "a", "", "", "b"), t, REPLACE));
        for (String name : new String[] {"no/child", "o/child"}) {
            report(name, "file", t -> Files.copy(new Parts(null, "ab"), t.resolveSibling(name)));
            report(name + " replacing", "file",
                    t -> Files.copy(new Parts(null, "ab"), t.resolveSibling(name), REPLACE));
        }
        report("a name too long", "none",
                t -> Files.copy(new Parts(null, "ab"), t.resolveSibling("n".repeat(256))));
        report("the longest name", "none",
                t -> Files.copy(new Parts(null, "ab"), t.resolveSibling("n".repeat(255)), REPLACE));
        for (String name : new String[] {"", "/", ".", ".."}) {
            report("the path '" + name + "'", "none", t -> Files.copy(new Parts(null, "ab"), Path.of(name)));
        }
        for (String name : new String[] {"d/.", "d/.."}) {
            report(name, "file", t -> Files.copy(new Parts(null, "ab"), t.resolveSibling(name), REPLACE));
        }
    }

    /** A new target keeps what arrived before the stream failed. */
    static void failures() throws IOException {
        Throwable[] ends = {new IOException("io"), new IllegalStateException("state"), new Boom()};
        for (Throwable end : ends) {
            for (CopyOption[] options : new CopyOption[][] {{}, {REPLACE}}) {
                report("fails with " + end.getMessage() + " " + options.length, "none", t -> {
                    try {
                        return Files.copy(new Parts(end, "ab"), t, options);
                    } catch (Throwable thrown) {
                        System.out.println("  the stream's own " + (thrown == end));
                        throw thrown;
                    }
                });
            }
        }
    }

    static void ownTransfer() throws IOException {
        OutputStream[] kept = new OutputStream[1];
        for (String kind : new String[] {"none", "file"}) {
            report("its own count", kind, t -> Files.copy(own(out -> {
                kept[0] = out;
                out.write('1');
                out.flush();
                out.write(new byte[] {'x', '2', '3', 'x'}, 1, 2);
                return 77;
            }), t, REPLACE));
            try {
                kept[0].write('4');
                System.out.println("  written late");
            } catch (IOException e) {
                System.out.println("  " + e.getClass().getName());
            }
            kept[0].flush();
            kept[0].close();
            report("closes what it writes to", kind, t -> Files.copy(own(out -> {
                out.write('1');
                out.close();
                out.close();
                return -5;
            }), t, REPLACE));
        }
        report("writes after closing", "none", t -> Files.copy(own(out -> {
            out.close();
            out.write('1');
            return 1;
        }), t, REPLACE));
        report("another file takes the new target", "none", t -> Files.copy(own(out -> {
            Files.delete(t);
            Files.writeString(t, "OTHER");
            out.write('1');
            return 1;
        }), t));
        report("the new target goes", "none", t -> Files.copy(own(out -> {
            Files.delete(t);
            out.write('1');
            throw new IOException("gone");
        }), t));
        report("from the target itself", "file", t -> {
            try (InputStream in = Files.newInputStream(t)) {
                long count = Files.copy(in, t, REPLACE);
                System.out.println("  left open " + in.read());
                return count;
            }
        });
        report("a byte array stream", "none", t -> {
            InputStream in = new ByteArrayInputStream(new byte[100_000]);
            long count = Files.copy(in, t.resolveSibling("big"));
            System.out.println("  size " + Files.size(t.resolveSibling("big")) + ", left " + in.available());
            return count;
        });
    }

    public static void main(String[] args) throws IOException {
        root = Files.createTempDirectory("copy-stream");
        try {
            arguments();
            targets();
            failures();
            ownTransfer();
        } catch (FileSystemException e) {
            System.out.println("unexpected " + e.getReason());
            throw e;
        } finally {
            try (Stream<Path> all = Files.walk(root)) {
                for (Path path : all.sorted(Comparator.reverseOrder()).toList()) {
                    Files.delete(path);
                }
            }
        }
    }
}
