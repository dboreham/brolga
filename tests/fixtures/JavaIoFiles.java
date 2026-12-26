import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.File;
import java.io.FileDescriptor;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.FileReader;
import java.io.FileWriter;
import java.io.IOException;
import java.io.OutputStream;
import java.io.RandomAccessFile;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;

/**
 * java.io file operations and the exception each errno becomes. Runs in a scratch directory that
 * holds `locked` (mode 000), `lockeddir` (mode 000) and `loop`, a symbolic link to itself.
 */
public class JavaIoFiles {
    interface Action {
        Object run() throws Exception;
    }

    static void check(String label, Action action) {
        String cwd = System.getProperty("user.dir");
        try {
            System.out.println(label + " -> " + String.valueOf(action.run()).replace(cwd, "<cwd>"));
        } catch (Exception e) {
            String message = String.valueOf(e.getMessage()).replace(cwd, "<cwd>");
            System.out.println(label + " !! " + e.getClass().getName() + ": " + message);
        }
    }

    /** As {@link #check}, with a NullPointerException's class only: its message names a variable. */
    static void refused(String label, Action action) {
        try {
            System.out.println(label + " -> " + action.run());
        } catch (NullPointerException e) {
            System.out.println(label + " !! NullPointerException");
        } catch (Exception e) {
            System.out.println(label + " !! " + e.getClass().getName() + ": " + e.getMessage());
        }
    }

    /** Writes of nothing, of no array and out of range: which of them a closed stream still takes. */
    static void writes(String label, OutputStream out) {
        refused(label + " empty", () -> {
            out.write(new byte[0]);
            out.write(new byte[2], 0, 0);
            out.write(new byte[2], 2, 0);
            return "passed";
        });
        for (int[] range : new int[][] {{3, 0}, {-1, 0}, {0, -1}, {1, 2}, {Integer.MAX_VALUE, Integer.MAX_VALUE}}) {
            try {
                out.write(new byte[2], range[0], range[1]);
                System.out.println(label + " range passed");
            } catch (IndexOutOfBoundsException e) {
                System.out.println(label + " range " + range[0] + " " + range[1] + " refused");
            } catch (IOException e) {
                System.out.println(label + " range " + e.getMessage());
            }
        }
        refused(label + " no array", () -> {
            out.write(null);
            return "passed";
        });
        refused(label + " no array, bad range", () -> {
            out.write(null, -1, -1);
            return "passed";
        });
        refused(label + " one byte", () -> {
            out.write(1);
            return "passed";
        });
    }

    static void closedWrites() throws IOException {
        FileOutputStream file = new FileOutputStream("w.txt");
        writes("open file", file);
        file.close();
        writes("closed file", file);
        writes("no descriptor", new FileOutputStream(new FileDescriptor()));
        OutputStream nio = Files.newOutputStream(Path.of("w.txt"));
        writes("open nio", nio);
        nio.close();
        writes("closed nio", nio);
        RandomAccessFile random = new RandomAccessFile("w.txt", "rw");
        random.close();
        refused("closed random empty", () -> {
            random.write(new byte[0]);
            return random.read(new byte[0]);
        });
        refused("closed random write of no array", () -> {
            random.write(null, -1, -1);
            return "passed";
        });
        refused("closed random read of no array", () -> random.read(null, -1, -1));
        refused("closed random readFully of no array", () -> {
            random.readFully(null, -1, -1);
            return "passed";
        });
    }

    static String sorted(String[] names) {
        if (names == null) {
            return "null";
        }
        String[] copy = names.clone();
        Arrays.sort(copy);
        return Arrays.toString(copy);
    }

    public static void main(String[] args) throws Exception {
        check("mkdirs", () -> new File("dir/sub").mkdirs());
        check("write", () -> {
            try (FileOutputStream out = new FileOutputStream("dir/f.txt")) {
                out.write("hello\n".getBytes(StandardCharsets.UTF_8));
                out.write('!');
            }
            return new File("dir/f.txt").length();
        });
        check("append", () -> {
            try (FileOutputStream out = new FileOutputStream(new File("dir", "f.txt"), true)) {
                out.write("more".getBytes(StandardCharsets.UTF_8), 1, 2);
            }
            return new File("dir/f.txt").length();
        });
        check("read all", () -> {
            try (FileInputStream in = new FileInputStream("dir/f.txt")) {
                return new String(in.readAllBytes(), StandardCharsets.UTF_8);
            }
        });
        check("read bytes", () -> {
            try (FileInputStream in = new FileInputStream(new File("dir/f.txt"))) {
                byte[] buf = new byte[4];
                int n = in.read(buf);
                int one = in.read();
                long skipped = in.skip(2);
                int available = in.available();
                long past = in.skip(100);
                return n + " " + one + " " + skipped + " " + available + " " + past + " " + in.read() + " " + in.available();
            }
        });
        check("truncate", () -> {
            new FileOutputStream("dir/f.txt").close();
            return new File("dir/f.txt").length();
        });
        check("writer reader", () -> {
            try (BufferedWriter w = new BufferedWriter(new FileWriter("text.txt"))) {
                w.write("café");
                w.newLine();
                w.write("line two");
            }
            try (FileWriter w = new FileWriter("text.txt", StandardCharsets.UTF_8, true)) {
                w.write("\nüber");
            }
            StringBuilder lines = new StringBuilder();
            try (BufferedReader r = new BufferedReader(new FileReader("text.txt"))) {
                String line;
                while ((line = r.readLine()) != null) {
                    lines.append('[').append(line).append(']');
                }
            }
            try (FileReader r = new FileReader(new File("text.txt"), StandardCharsets.ISO_8859_1)) {
                lines.append(" latin1 first ").append(r.read()).append(' ').append(r.read());
            }
            return lines;
        });

        check("fis missing", () -> new FileInputStream("missing"));
        check("fis dir", () -> new FileInputStream("dir"));
        check("fis locked", () -> new FileInputStream("locked"));
        check("fis notdir", () -> new FileInputStream("text.txt/x"));
        check("fis empty", () -> new FileInputStream(""));
        check("fis nul", () -> new FileInputStream("a\0b"));
        check("fos nodir", () -> new FileOutputStream("nodir/x"));
        check("fos dir", () -> new FileOutputStream("dir"));
        check("fos locked", () -> new FileOutputStream("locked"));
        check("fos lockeddir", () -> new FileOutputStream("lockeddir/x"));
        check("fis loop", () -> new FileInputStream("loop"));
        check("fos loop", () -> new FileOutputStream("loop"));
        check("fos dir", () -> new FileOutputStream("."));
        check("file loop", () -> new File("loop").exists() + " " + new File("loop").length() + " "
                + new File("loop").isFile());
        check("reader missing", () -> new FileReader("missing"));
        check("writer nodir", () -> new FileWriter("nodir/x"));
        check("read closed", () -> {
            FileInputStream in = new FileInputStream("text.txt");
            in.close();
            in.close();
            return in.read();
        });
        check("write closed", () -> {
            FileOutputStream out = new FileOutputStream("w.txt");
            out.close();
            out.write(1);
            return "wrote";
        });
        check("bad range", () -> new FileInputStream("text.txt").read(new byte[2], 1, 2));
        closedWrites();

        check("createNewFile", () -> new File("new.txt").createNewFile() + " " + new File("new.txt").createNewFile());
        check("createNewFile nodir", () -> new File("nodir/x").createNewFile());
        check("createNewFile dir", () -> new File("dir").createNewFile());
        check("createNewFile lockeddir", () -> new File("lockeddir/x").createNewFile());
        check("createNewFile empty", () -> new File("").createNewFile());

        check("names", () -> new File("a//b/").getPath() + "|" + new File("/").getName() + "|"
                + new File("/").getParent() + "|" + new File("/a").getParent() + "|" + new File("a").getParent()
                + "|" + new File("", "x").getPath() + "|" + new File((String) null, "x").getPath() + "|"
                + new File("a", "/b").getPath() + "|" + new File("/", "b").getPath() + "|"
                + new File("a/", "").getPath() + "|" + new File("a/b.txt").getName() + "|"
                + new File(new File("a"), "b").getParentFile());
        check("absolute", () -> new File("a").getAbsolutePath() + " " + new File("/x/y").getAbsolutePath()
                + " " + new File("").getAbsoluteFile() + " " + new File("a").isAbsolute() + " " + new File("/a").isAbsolute());
        check("empty path", () -> new File("").exists() + " " + new File("").isDirectory() + " "
                + new File("").isFile() + " " + (new File("").length() > 0) + " " + sorted(new File("").list()));
        check("queries", () -> new File("text.txt").exists() + " " + new File("text.txt").isFile() + " "
                + new File("dir").isDirectory() + " " + new File("missing").exists() + " "
                + new File("missing").length() + " " + new File("missing").lastModified() + " "
                + (new File("text.txt").lastModified() > 0) + " " + new File("a\0b").exists());
        check("access", () -> new File("locked").canRead() + " " + new File("locked").canWrite() + " "
                + new File("dir").canExecute() + " " + new File("text.txt").canRead() + " "
                + new File("text.txt").canWrite() + " " + new File("missing").canRead());
        check("list", () -> sorted(new File("dir").list()) + " " + sorted(new File("missing").list()) + " "
                + sorted(new File("text.txt").list()) + " " + sorted(new File(".").list((d, n) -> n.endsWith(".txt"))));
        check("listFiles", () -> {
            File[] files = new File("dir").listFiles(File::isDirectory);
            return files.length + " " + files[0].getPath() + " " + new File("dir").listFiles().length;
        });
        check("delete", () -> new File("dir/f.txt").delete() + " " + new File("dir").delete() + " "
                + new File("missing").delete() + " " + new File("dir/sub").delete() + " " + new File("dir").delete());
        check("mkdir", () -> new File("m").mkdir() + " " + new File("m").mkdir() + " " + new File("q/r").mkdir()
                + " " + new File("q/r").mkdirs() + " " + new File("q/r").mkdirs() + " " + new File("text.txt/z").mkdirs());
        check("identity", () -> new File("a/b").equals(new File("a//b/")) + " " + new File("a").compareTo(new File("b"))
                + " " + new File("x").hashCode() + " " + new File("a/b").toPath() + " " + new File(".x").isHidden()
                + " " + new File("dir/.x").isHidden() + " " + new File("x").isHidden());
        check("separators", () -> File.separator + File.separatorChar + File.pathSeparator + File.pathSeparatorChar);
    }
}
