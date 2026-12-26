import java.io.IOException;
import java.nio.file.FileSystemException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.attribute.FileAttribute;
import java.nio.file.attribute.PosixFileAttributeView;
import java.nio.file.attribute.PosixFilePermission;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;

/** Permissions, access checks, and creating files and folders with initial attributes. */
public class FilesPermissions {
    /**
     * A file of root's on Linux and macOS. macOS refuses to change or link it, as Linux does. For a
     * file such as {@code /etc/passwd} it asks the person at the screen first, and the call waits.
     */
    static final Path OF_ROOT = Path.of("/usr/bin/env");

    /** Whether root runs this, for whom a change to {@link #OF_ROOT} could succeed. */
    static boolean isRoot() throws IOException {
        return Files.getOwner(Path.of("f")).equals(Files.getOwner(Path.of("/")));
    }

    interface Call {
        Object run() throws Exception;
    }

    static void check(String label, Call call) {
        String result;
        try {
            result = "-> " + call.run();
        } catch (NullPointerException e) {
            result = "!! NullPointerException";
        } catch (ClassCastException e) {
            result = "!! ClassCastException";
        } catch (Exception e) {
            result = "!! " + e.getClass().getName() + ": " + e.getMessage();
        }
        System.out.println(label + " " + result.replaceAll("[0-9]{12,}", "N"));
    }

    static String mode(Path p) throws IOException {
        return PosixFilePermissions.toString(Files.getPosixFilePermissions(p, LinkOption.NOFOLLOW_LINKS));
    }

    static String octal(Path p) throws IOException {
        return Integer.toOctalString((Integer) Files.getAttribute(p, "unix:mode", LinkOption.NOFOLLOW_LINKS));
    }

    public static void main(String[] args) throws Exception {
        reading();
        setting();
        access();
        creating();
        initialAttributes();
        createDirectoriesCases();
        temporaries();
    }

    /** createDirectories: what is made and what a failure names. */
    static void createDirectoriesCases() throws IOException {
        Files.createDirectory(Path.of("cd"));
        Files.createFile(Path.of("cd/f"));
        Files.createSymbolicLink(Path.of("cd/dangling"), Path.of("nowhere"));
        Files.createSymbolicLink(Path.of("cd/loop"), Path.of("loop"));
        Files.createDirectory(Path.of("cd/real"));
        Files.createSymbolicLink(Path.of("cd/link"), Path.of("real"));
        Files.createSymbolicLink(Path.of("cd/filelink"), Path.of("f"));
        String here = Path.of("").toAbsolutePath().toString();
        for (String path : new String[] {"", ".", "..", "/", "cd", "cd/", "cd/f", "cd/link", "cd/filelink",
            "cd/dangling", "cd/loop", "cd/f/a", "cd/f/a/b/c", "cd/filelink/a/b", "cd/dangling/a", "cd/dangling/a/b",
            "cd/loop/a", "cd/loop/a/b", "cd/link/x", "cd/link/y/z", "cd/a/b/c", "cd/new/..", "cd/n2/.",
            "cd/n3/../n4", "cd/n5/n6/../n7", "cd/f/..", "cd/f/../g", "cd/f/x/..", "cd/f/x/../y", "cd/f/x/../..",
            "cd/a1/../a2/..", "cd/b1/b2/../..", "cd/../cd/h/i", "cd//j///k/", "/proc/version/a", "/proc/nope/a",
            "cd/" + "x".repeat(300), "cd/m/" + "x".repeat(300) + "/z", "cd/a2/./..", "cd/b3/c3/./..",
            "cd/u/./v", "cd/f/.", "cd/f/./g", "cd/f/x/y/../z", "cd/real/x/../../a3", "cd/m2/../f",
            "cd/m3/../dangling", "cd/m4/../dangling/a", "cd/real/../dangling", "cd/real/../f", "cd/./dangling",
            "cd/dangling/.", "cd/dangling/..", "cd/loop/.", "cd/loop/..", "cd/real/" + "x".repeat(300) + "/y",
            "cd/" + "x".repeat(300) + "/..", "cd/n4/" + "x".repeat(300) + "/..",
            "cd/o/" + "x".repeat(300) + "/../k",
            Path.of("cd/dangling").toAbsolutePath().toString()}) {
            String label = "createDirectories [" + path + "] ";
            try {
                Path given = Path.of(path);
                Path made = Files.createDirectories(given, perms("rwxr-x---"));
                System.out.println((label + (made == given) + " " + Files.isDirectory(made)).replace(here, "HERE"));
            } catch (FileSystemException e) {
                System.out.println((label + e.getClass().getSimpleName() + " " + e.getFile() + " " + e.getReason())
                        .replace(here, "HERE"));
            }
        }
        for (String path : new String[] {"cd", "cd/f", "cd/f/a", "cd/e/a"}) {
            check("createDirectories refused attribute [" + path + "]",
                    () -> Files.createDirectories(Path.of(path), new Custom("x:y", 1)));
        }
        check("createDirectories second attribute refused",
                () -> Files.createDirectories(Path.of("cd/e/a"), perms("rwx------"), new Custom("x:y", 1)));
        check("createDirectories nothing made", () -> Files.exists(Path.of("cd/e")));
        check("createDirectories without owner write", () -> {
            try {
                return Files.createDirectories(Path.of("cd/w/a"), perms("r-x------"));
            } catch (FileSystemException e) {
                return e.getClass().getSimpleName() + " " + e.getFile().replace(here, "HERE") + " " + mode(Path.of("cd/w"));
            }
        });
        try (var tree = Files.walk(Path.of("cd"))) {
            System.out.println(tree.map(Path::toString).sorted().toList());
        }
    }

    static void reading() {
        for (String name : new String[] { "f", "d", "lf", "ld", "dangling", "circle", "nowhere", "f/under", "locked/f",
            "unreadable", "readonly", "exec", "setuid", "sticky" }) {
            Path p = Path.of(name);
            check("get " + name, () -> new TreeSet<>(Files.getPosixFilePermissions(p).stream()
                    .map(Object::toString).toList()));
            check("get " + name + " as text", () -> PosixFilePermissions.toString(Files.getPosixFilePermissions(p)));
            check("get " + name + " nofollow", () -> PosixFilePermissions.toString(
                    Files.getPosixFilePermissions(p, LinkOption.NOFOLLOW_LINKS)));
            check("mode " + name, () -> octal(p));
        }
        check("get null path", () -> Files.getPosixFilePermissions(null));
        check("get null option", () -> Files.getPosixFilePermissions(Path.of("f"), (LinkOption) null));
        check("get is modifiable", () -> {
            Set<PosixFilePermission> s = Files.getPosixFilePermissions(Path.of("f"));
            s.add(PosixFilePermission.OTHERS_EXECUTE);
            return PosixFilePermissions.toString(s) + " " + PosixFilePermissions.toString(
                    Files.getPosixFilePermissions(Path.of("f")));
        });
    }

    static List<Set<PosixFilePermission>> samples() {
        List<Set<PosixFilePermission>> sets = new ArrayList<>();
        sets.add(EnumSet.noneOf(PosixFilePermission.class));
        sets.add(EnumSet.allOf(PosixFilePermission.class));
        for (PosixFilePermission one : PosixFilePermission.values()) {
            sets.add(EnumSet.of(one));
        }
        for (String text : new String[] { "rw-r--r--", "rwxr-xr-x", "rw-------", "rwx------", "r--r--r--", "-w-------",
            "--x--x--x", "rwxrwxrwx", "rw-rw-rw-", "rwxrwx---", "rwx---rwx", "---rwxrwx", "r-xr-xr-x", "-wx-wx-wx" }) {
            sets.add(PosixFilePermissions.fromString(text));
        }
        return sets;
    }

    static void setting() throws IOException {
        Path p = Path.of("setting");
        Path d = Path.of("setdir");
        check("make", () -> Files.writeString(p, "x") + " " + Files.createDirectory(d));
        for (Set<PosixFilePermission> perms : samples()) {
            String text = PosixFilePermissions.toString(perms);
            check("set " + text + " on a file", () -> {
                Path back = Files.setPosixFilePermissions(p, perms);
                return back + " " + mode(p) + " " + octal(p);
            });
            check("set " + text + " on a directory", () -> {
                Files.setPosixFilePermissions(d, perms);
                return mode(d) + " " + octal(d);
            });
        }
        // Restore what a later check needs.
        check("restore", () -> {
            Files.setPosixFilePermissions(p, PosixFilePermissions.fromString("rw-r--r--"));
            Files.setPosixFilePermissions(d, PosixFilePermissions.fromString("rwxr-xr-x"));
            return mode(p) + mode(d);
        });
        check("set drops setuid", () -> {
            Files.setAttribute(p, "unix:mode", 04755);
            Files.setPosixFilePermissions(p, PosixFilePermissions.fromString("rwxr-xr-x"));
            return octal(p);
        });
        check("set drops setgid on a directory", () -> {
            Files.setAttribute(d, "unix:mode", 02755);
            Files.setPosixFilePermissions(d, PosixFilePermissions.fromString("rwxr-xr-x"));
            return octal(d);
        });
        check("set keeps a sticky directory?", () -> {
            Files.setAttribute(d, "unix:mode", 01755);
            Files.setPosixFilePermissions(d, PosixFilePermissions.fromString("rwxr-xr-x"));
            return octal(d);
        });
        check("set through a link", () -> {
            Files.setPosixFilePermissions(Path.of("lf"), PosixFilePermissions.fromString("rw-------"));
            return mode(Path.of("f")) + " " + mode(Path.of("lf"));
        });
        check("set through a link to a directory", () -> {
            Files.setPosixFilePermissions(Path.of("ld"), PosixFilePermissions.fromString("rwx------"));
            return mode(Path.of("d"));
        });
        check("set on a dangling link", () -> Files.setPosixFilePermissions(Path.of("dangling"),
                PosixFilePermissions.fromString("rw-------")));
        check("set on a link to itself", () -> Files.setPosixFilePermissions(Path.of("circle"),
                PosixFilePermissions.fromString("rw-------")));
        check("set on a missing file", () -> Files.setPosixFilePermissions(Path.of("nowhere"),
                PosixFilePermissions.fromString("rw-------")));
        check("set under a file", () -> Files.setPosixFilePermissions(Path.of("f/under"),
                PosixFilePermissions.fromString("rw-------")));
        check("set in a locked directory", () -> Files.setPosixFilePermissions(Path.of("locked/f"),
                PosixFilePermissions.fromString("rw-------")));
        if (!isRoot()) {
            check("set on another user's file", () -> Files.setPosixFilePermissions(OF_ROOT,
                    PosixFilePermissions.fromString("rwxr-xr-x")));
        }
        check("set on the root", () -> Files.setPosixFilePermissions(Path.of("/"),
                PosixFilePermissions.fromString("rwxr-xr-x")));
        check("set null path", () -> Files.setPosixFilePermissions(null, PosixFilePermissions.fromString("rw-------")));
        check("set null permissions", () -> Files.setPosixFilePermissions(p, null));
        check("set a null element", () -> {
            Set<PosixFilePermission> s = new HashSet<>();
            s.add(PosixFilePermission.OWNER_READ);
            s.add(null);
            return Files.setPosixFilePermissions(p, s);
        });
        check("the file was not changed by a failed set", () -> mode(p));
        check("set from an immutable set", () -> {
            Files.setPosixFilePermissions(p, Set.of(PosixFilePermission.OWNER_READ, PosixFilePermission.OWNER_WRITE));
            return mode(p);
        });
        check("set from a sorted set", () -> {
            Files.setPosixFilePermissions(p, new TreeSet<>(Set.of(PosixFilePermission.OWNER_READ)));
            return mode(p);
        });
        // Through the view.
        check("view set", () -> {
            PosixFileAttributeView v = Files.getFileAttributeView(p, PosixFileAttributeView.class);
            v.setPermissions(PosixFilePermissions.fromString("rwx------"));
            return mode(p);
        });
        check("view set on a link, not following", () -> {
            PosixFileAttributeView v = Files.getFileAttributeView(Path.of("lf"), PosixFileAttributeView.class,
                    LinkOption.NOFOLLOW_LINKS);
            v.setPermissions(PosixFilePermissions.fromString("rwx------"));
            return mode(Path.of("lf")) + " " + mode(Path.of("f"));
        });
        check("view set on a link, following", () -> {
            PosixFileAttributeView v = Files.getFileAttributeView(Path.of("lf"), PosixFileAttributeView.class);
            v.setPermissions(PosixFilePermissions.fromString("rwxr-x---"));
            return mode(Path.of("lf")) + " " + mode(Path.of("f"));
        });
        check("view set on a missing file", () -> {
            Files.getFileAttributeView(Path.of("nowhere"), PosixFileAttributeView.class)
                    .setPermissions(PosixFilePermissions.fromString("rwx------"));
            return "set";
        });
        check("view set null", () -> {
            Files.getFileAttributeView(p, PosixFileAttributeView.class).setPermissions(null);
            return "set";
        });
        check("setAttribute through a link", () -> {
            Files.setAttribute(Path.of("lf"), "posix:permissions", PosixFilePermissions.fromString("rw-------"),
                    LinkOption.NOFOLLOW_LINKS);
            return mode(Path.of("lf")) + " " + mode(Path.of("f"));
        });
        check("a read-only file is still written by its owner's chmod", () -> {
            Path ro = Path.of("readonly");
            Files.setPosixFilePermissions(ro, PosixFilePermissions.fromString("rw-r--r--"));
            return mode(ro);
        });
    }

    static void access() {
        for (String name : new String[] { "f", "d", "lf", "ld", "dangling", "circle", "nowhere", "f/under", "locked",
            "locked/f", "unreadable", "readonly", "exec", "noexec", "ownwrite", "/etc/passwd", "/etc/shadow", "/bin/sh",
            "/", "/root", "/proc/self/mem", "/dev/null", "" }) {
            Path p = Path.of(name);
            check("access " + name, () -> Files.isReadable(p) + " " + Files.isWritable(p) + " " + Files.isExecutable(p));
        }
        check("access null readable", () -> Files.isReadable(null));
        check("access null writable", () -> Files.isWritable(null));
        check("access null executable", () -> Files.isExecutable(null));
        // Access is checked against the mode at the time.
        check("access follows a change", () -> {
            Path p = Path.of("changing");
            Files.writeString(p, "x");
            List<String> seen = new ArrayList<>();
            for (String mode : new String[] { "rw-------", "r--------", "---------", "-w-------", "--x------",
                "rwx------" }) {
                Files.setPosixFilePermissions(p, PosixFilePermissions.fromString(mode));
                seen.add(mode + " " + Files.isReadable(p) + Files.isWritable(p) + Files.isExecutable(p));
            }
            return seen;
        });
        check("access of a directory", () -> {
            Path p = Path.of("changingdir");
            Files.createDirectory(p);
            List<String> seen = new ArrayList<>();
            for (String mode : new String[] { "rwx------", "r--------", "---------", "-wx------", "--x------" }) {
                Files.setPosixFilePermissions(p, PosixFilePermissions.fromString(mode));
                seen.add(mode + " " + Files.isReadable(p) + Files.isWritable(p) + Files.isExecutable(p));
            }
            Files.setPosixFilePermissions(p, PosixFilePermissions.fromString("rwx------"));
            return seen;
        });
    }

    static void creating() {
        check("createFile", () -> {
            Path p = Files.createFile(Path.of("made"));
            return p + " " + mode(p) + " " + Files.size(p);
        });
        check("createDirectory", () -> {
            Path p = Files.createDirectory(Path.of("madedir"));
            return p + " " + mode(p);
        });
        check("createDirectories", () -> {
            Path p = Files.createDirectories(Path.of("deep/er/still"));
            return p + " " + mode(Path.of("deep")) + " " + mode(Path.of("deep/er")) + " " + mode(p);
        });
    }

    static FileAttribute<Set<PosixFilePermission>> perms(String text) {
        return PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString(text));
    }

    /** An attribute that is not the permissions, or has the wrong kind of value. */
    record Custom(String name, Object value) implements FileAttribute<Object> {
    }

    /** An attribute that says when it is asked for its name and for its value. */
    static FileAttribute<Object> logged(StringBuilder calls, String id, String name, Object value) {
        return new FileAttribute<Object>() {
            @Override
            public String name() {
                calls.append(id).append(".name ");
                return name;
            }

            @Override
            public Object value() {
                calls.append(id).append(".value ");
                return value;
            }
        };
    }

    static void attributeCalls() {
        StringBuilder calls = new StringBuilder();
        FileAttribute<Object> read = logged(calls, "read", "unix:permissions", Set.of(PosixFilePermission.OWNER_READ));
        FileAttribute<Object> write = logged(calls, "write", "posix:permissions", Set.of(PosixFilePermission.OWNER_WRITE));
        check("a repeated attribute", () -> mode(Files.createFile(Path.of("logged1"), read, write, read)));
        System.out.println(calls);
        calls.setLength(0);
        check("a refused attribute after a good one",
                () -> Files.createDirectory(Path.of("logged2"), read, logged(calls, "owner", "posix:owner", "x"), write));
        System.out.println(calls);
        calls.setLength(0);
        check("an attribute without a name", () -> Files.createFile(Path.of("logged3"), logged(calls, "none", null, "x")));
        System.out.println(calls);
    }

    static void initialAttributes() {
        attributeCalls();
        String[] texts = { "rwxrwxrwx", "rwx------", "rw-r-----", "---------", "r--r--r--", "rwxr-xr-x", "-w--w--w-",
            "rwxrwx---", "--x------" };
        int n = 0;
        for (String text : texts) {
            int k = n++;
            check("createFile " + text, () -> {
                Path p = Files.createFile(Path.of("a" + k), perms(text));
                return p + " " + mode(p) + " " + octal(p);
            });
            check("createDirectory " + text, () -> {
                Path p = Files.createDirectory(Path.of("da" + k), perms(text));
                return p + " " + mode(p);
            });
        }
        check("createDirectories with permissions", () -> {
            Path p = Files.createDirectories(Path.of("newdeep/er/still"), perms("rwx--x---"));
            return mode(Path.of("newdeep")) + " " + mode(Path.of("newdeep/er")) + " " + mode(p);
        });
        check("createDirectories partly there", () -> {
            Files.createDirectory(Path.of("part"));
            Path p = Files.createDirectories(Path.of("part/er/still"), perms("rwx--x---"));
            return mode(Path.of("part")) + " " + mode(Path.of("part/er")) + " " + mode(p);
        });
        check("createDirectories that exist", () -> {
            Path p = Files.createDirectories(Path.of("part/er/still"), perms("rwx------"));
            return mode(p);
        });
        check("two permission attributes", () -> {
            Path p = Files.createFile(Path.of("two"), perms("rwx------"), perms("rw-rw----"));
            return mode(p);
        });
        check("an empty set of attributes", () -> {
            Path p = Files.createFile(Path.of("none"));
            return mode(p);
        });
        Object[][] bad = { { "posix:owner", "x" }, { "posix:group", "x" }, { "owner:owner", "x" }, { "size", 1 },
            { "unix:mode", 0600 }, { "basic:lastModifiedTime", "x" }, { "bogus", 1 }, { "", 1 },
            { "posix:permissions", "rwx------" }, { "posix:permissions", 5 }, { "posix:permissions", null },
            { "posix:permissions", List.of(PosixFilePermission.OWNER_READ) },
            { "posix:permissions", Set.of("x") }, { "unix:permissions", Set.of() }, { "basic:permissions", Set.of() },
            { "posix:Permissions", Set.of() }, { "permissions", Set.of() } };
        int m = 0;
        for (Object[] attribute : bad) {
            int k = m++;
            FileAttribute<?> custom = new Custom((String) attribute[0], attribute[1]);
            check("createFile with " + attribute[0] + " = " + attribute[1], () -> {
                Path p = Files.createFile(Path.of("b" + k), custom);
                return p + " " + mode(p);
            });
            check("createDirectory with " + attribute[0] + " = " + attribute[1], () -> {
                Path p = Files.createDirectory(Path.of("db" + k), custom);
                return p + " " + mode(p);
            });
            check("nothing was created by " + attribute[0], () -> Files.exists(Path.of("b" + k), LinkOption.NOFOLLOW_LINKS)
                    + " " + Files.exists(Path.of("db" + k), LinkOption.NOFOLLOW_LINKS));
        }
        check("a null attribute", () -> Files.createFile(Path.of("n1"), (FileAttribute<?>) null));
        check("a null attribute list", () -> Files.createFile(Path.of("n2"), (FileAttribute<?>[]) null));
        check("a null attribute, nothing was created", () -> Files.exists(Path.of("n1")) + " " + Files.exists(Path.of("n2")));
        check("a null attribute for a directory", () -> Files.createDirectory(Path.of("n3"), (FileAttribute<?>) null));
        check("a null set of permissions", () -> Files.createFile(Path.of("n4"), new Custom("posix:permissions", null)));
        check("permissions on an existing file", () -> Files.createFile(Path.of("a0"), perms("rwx------")));
        check("the file is as it was", () -> mode(Path.of("a0")));
        check("permissions on an existing directory", () -> Files.createDirectory(Path.of("da0"), perms("rwx------")));
        check("permissions in a missing directory", () -> Files.createFile(Path.of("no/such", "x"), perms("rwx------")));
        check("permissions in a locked directory", () -> Files.createFile(Path.of("locked/x"), perms("rwx------")));
        check("createFile null path", () -> Files.createFile(null, perms("rwx------")));
        check("the attributes are checked before the path", () -> Files.createFile(Path.of("a0"),
                new Custom("posix:owner", "x")));
        check("an immutable set", () -> {
            Path p = Files.createFile(Path.of("imm"), PosixFilePermissions.asFileAttribute(
                    Set.of(PosixFilePermission.OWNER_READ)));
            return mode(p);
        });
        check("a set that changes after the attribute was made", () -> {
            Set<PosixFilePermission> s = EnumSet.of(PosixFilePermission.OWNER_READ);
            FileAttribute<Set<PosixFilePermission>> a = PosixFilePermissions.asFileAttribute(s);
            s.add(PosixFilePermission.OWNER_WRITE);
            return mode(Files.createFile(Path.of("changed"), a));
        });
        check("the attribute's value", () -> {
            FileAttribute<Set<PosixFilePermission>> a = perms("rwx------");
            return a.name() + " " + a.value().size() + " " + (a.equals(perms("rwx------"))) + " " + a.value().getClass()
                    .equals(HashSet.class);
        });
    }

    static void temporaries() {
        Path dir = Path.of("tmp");
        check("make the folder", () -> Files.createDirectory(dir));
        check("temp file", () -> {
            Path p = Files.createTempFile(dir, "t", ".x");
            return p.getParent() + " " + mode(p);
        });
        check("temp file with permissions", () -> {
            Path p = Files.createTempFile(dir, "t", ".x", perms("rw-r-----"));
            return mode(p);
        });
        check("temp file with all permissions", () -> {
            Path p = Files.createTempFile(dir, "t", ".x", perms("rwxrwxrwx"));
            return mode(p);
        });
        check("temp file with no permissions", () -> {
            Path p = Files.createTempFile(dir, "t", ".x", perms("---------"));
            return mode(p);
        });
        check("temp file with permissions and a bad attribute", () -> Files.createTempFile(dir, "t", ".x",
                perms("rw-r-----"), new Custom("posix:owner", "x")));
        check("temp file with a bad attribute", () -> Files.createTempFile(dir, "t", ".x", new Custom("size", 1)));
        check("temp file with a null attribute", () -> Files.createTempFile(dir, "t", ".x", (FileAttribute<?>) null));
        check("temp directory", () -> {
            Path p = Files.createTempDirectory(dir, "t");
            return mode(p);
        });
        check("temp directory with permissions", () -> {
            Path p = Files.createTempDirectory(dir, "t", perms("rwxr-x---"));
            return mode(p);
        });
        check("temp directory with a bad attribute", () -> Files.createTempDirectory(dir, "t",
                new Custom("posix:group", "x")));
        check("temp directory with a null attribute", () -> Files.createTempDirectory(dir, "t", (FileAttribute<?>) null));
        check("temp file in a missing folder", () -> Files.createTempFile(Path.of("nowhere"), "t", ".x",
                perms("rw-------")));
        check("only the permitted ones are left", () -> {
            try (var s = Files.list(dir)) {
                return s.count();
            }
        });
    }
}
