import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.attribute.BasicFileAttributeView;
import java.nio.file.attribute.BasicFileAttributes;
import java.nio.file.attribute.FileAttributeView;
import java.nio.file.attribute.FileOwnerAttributeView;
import java.nio.file.attribute.FileTime;
import java.nio.file.attribute.GroupPrincipal;
import java.nio.file.attribute.PosixFileAttributeView;
import java.nio.file.attribute.PosixFileAttributes;
import java.nio.file.attribute.PosixFilePermission;
import java.nio.file.attribute.PosixFilePermissions;
import java.nio.file.attribute.UserPrincipal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

/** Attributes, attribute views, time stamps and the string form of both. */
public class FilesAttributes {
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

    /** Prints what {@code call} returns or throws. */
    static void check(String label, Call call) {
        String result;
        try {
            result = "-> " + call.run();
        } catch (NullPointerException e) {
            result = "!! NullPointerException";
        } catch (ClassCastException e) {
            // The message names classes of the implementation.
            result = "!! ClassCastException";
        } catch (Exception e) {
            result = "!! " + e.getClass().getName() + ": " + e.getMessage();
        }
        System.out.println(label + " " + result.replaceAll("ino=[0-9]+", "ino=N").replaceAll("dev=[0-9a-fx]+", "dev=N"));
    }

    static final LinkOption[] NO_FOLLOW = { LinkOption.NOFOLLOW_LINKS };
    static final LinkOption[] FOLLOW = {};

    public static void main(String[] args) throws Exception {
        basic();
        posix();
        views();
        strings();
        times();
        setting();
        principals();
        fileTime();
        permissionSets();
    }

    static String kind(BasicFileAttributes a) {
        return (a.isDirectory() ? "D" : "") + (a.isRegularFile() ? "F" : "") + (a.isSymbolicLink() ? "L" : "")
                + (a.isOther() ? "O" : "");
    }

    /** A time stamp, unless it is from when the file was made, which differs from run to run. */
    static String stamp(FileTime time) {
        return Math.abs(time.toMillis() - System.currentTimeMillis()) < 86_400_000L ? "recent" : time.toString();
    }

    /** What a program can rely on of one set of attributes. Directory sizes and some times vary. */
    static String show(BasicFileAttributes a) {
        return kind(a) + " size " + (a.isRegularFile() || a.isSymbolicLink() ? a.size() : -1) + " modified "
                + stamp(a.lastModifiedTime()) + " key " + (a.fileKey() != null) + " "
                + (a.creationTime() != null && a.lastAccessTime() != null);
    }

    static String perms(Set<PosixFilePermission> permissions) {
        return PosixFilePermissions.toString(permissions);
    }

    static void basic() {
        String[] paths = { "f", "d", "lf", "ld", "dangling", "circle", "nowhere", "f/under", "unreadable", "locked/f",
            "empty", "pipe", "/dev/null", "old", "" };
        for (String name : paths) {
            Path p = Path.of(name);
            check("basic " + name, () -> show(Files.readAttributes(p, BasicFileAttributes.class)));
            check("basic " + name + " nofollow",
                    () -> show(Files.readAttributes(p, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS)));
            check("posix " + name, () -> {
                PosixFileAttributes a = Files.readAttributes(p, PosixFileAttributes.class);
                return show(a) + " " + perms(a.permissions()) + " " + a.owner().equals(a.owner());
            });
            check("posix " + name + " nofollow", () -> {
                PosixFileAttributes a = Files.readAttributes(p, PosixFileAttributes.class, NO_FOLLOW);
                return show(a) + " " + perms(a.permissions());
            });
        }
        check("types", () -> {
            BasicFileAttributes a = Files.readAttributes(Path.of("f"), BasicFileAttributes.class);
            PosixFileAttributes b = Files.readAttributes(Path.of("f"), PosixFileAttributes.class);
            return (a instanceof PosixFileAttributes) + " " + (b instanceof BasicFileAttributes);
        });
        check("null path", () -> Files.readAttributes(null, BasicFileAttributes.class));
        check("null type", () -> Files.readAttributes(Path.of("f"), (Class<BasicFileAttributes>) null));
        check("null option", () -> Files.readAttributes(Path.of("f"), BasicFileAttributes.class, (LinkOption) null));
        check("file key twice", () -> {
            Object one = Files.readAttributes(Path.of("f"), BasicFileAttributes.class).fileKey();
            Object two = Files.readAttributes(Path.of("hf"), BasicFileAttributes.class).fileKey();
            Object other = Files.readAttributes(Path.of("d"), BasicFileAttributes.class).fileKey();
            return one.equals(two) + " " + one.equals(other) + " " + (one.hashCode() == two.hashCode()) + " "
                    + one.toString().replaceAll("[0-9a-f]+", "N");
        });
        check("file key of a link", () -> {
            Object link = Files.readAttributes(Path.of("lf"), BasicFileAttributes.class, NO_FOLLOW).fileKey();
            Object target = Files.readAttributes(Path.of("f"), BasicFileAttributes.class).fileKey();
            Object followed = Files.readAttributes(Path.of("lf"), BasicFileAttributes.class).fileKey();
            return link.equals(target) + " " + followed.equals(target);
        });
        check("times of f", () -> {
            BasicFileAttributes a = Files.readAttributes(Path.of("f"), BasicFileAttributes.class);
            return a.lastModifiedTime() + " " + a.lastModifiedTime().toMillis();
        });
        check("a snapshot", () -> {
            Path p = Path.of("snap");
            Files.writeString(p, "12345");
            BasicFileAttributes a = Files.readAttributes(p, BasicFileAttributes.class);
            Files.writeString(p, "123");
            return a.size() + " " + Files.size(p);
        });
        check("a creation time", () -> {
            BasicFileAttributes a = Files.readAttributes(Path.of("f"), BasicFileAttributes.class);
            // Where the file system records a creation time it is the one a program reads.
            return a.creationTime().compareTo(a.lastModifiedTime()) <= 0 || a.creationTime().toMillis() > 0;
        });
    }

    static void posix() {
        check("posix permissions of f", () -> perms(Files.readAttributes(Path.of("f"), PosixFileAttributes.class)
                .permissions()));
        check("permissions are a copy", () -> {
            PosixFileAttributes a = Files.readAttributes(Path.of("f"), PosixFileAttributes.class);
            Set<PosixFilePermission> p = a.permissions();
            p.clear();
            return perms(a.permissions()) + " " + perms(Files.getPosixFilePermissions(Path.of("f")));
        });
        check("owner and group", () -> {
            PosixFileAttributes a = Files.readAttributes(Path.of("f"), PosixFileAttributes.class);
            UserPrincipal user = a.owner();
            GroupPrincipal group = a.group();
            return (user.getName() != null) + " " + user.getName().equals(user.toString()) + " "
                    + group.getName().equals(group.toString()) + " " + user.equals(a.owner()) + " "
                    + (user.hashCode() == a.owner().hashCode()) + " " + user.equals(group) + " " + user.equals(null)
                    + " " + (user instanceof GroupPrincipal) + " " + (group instanceof UserPrincipal);
        });
        check("root", () -> {
            PosixFileAttributes a = Files.readAttributes(Path.of("/"), PosixFileAttributes.class);
            return a.owner() + " " + a.group() + " " + a.owner().getName();
        });
        check("etc shadow group", () -> Files.readAttributes(Path.of("/etc/passwd"), PosixFileAttributes.class)
                .group());
        check("owner differs by file", () -> {
            UserPrincipal mine = Files.getOwner(Path.of("f"));
            UserPrincipal root = Files.getOwner(Path.of("/"));
            return mine.equals(root) + " " + mine.equals(Files.getOwner(Path.of("d")));
        });
    }

    static void views() {
        check("basic view", () -> {
            BasicFileAttributeView v = Files.getFileAttributeView(Path.of("f"), BasicFileAttributeView.class);
            return v.name() + " " + show(v.readAttributes());
        });
        check("posix view", () -> {
            PosixFileAttributeView v = Files.getFileAttributeView(Path.of("f"), PosixFileAttributeView.class);
            return v.name() + " " + show(v.readAttributes()) + " " + perms(v.readAttributes().permissions());
        });
        check("owner view", () -> {
            FileOwnerAttributeView v = Files.getFileAttributeView(Path.of("f"), FileOwnerAttributeView.class);
            return v.name() + " " + v.getOwner().equals(Files.getOwner(Path.of("f")));
        });
        check("a view of a missing file", () -> {
            BasicFileAttributeView v = Files.getFileAttributeView(Path.of("nowhere"), BasicFileAttributeView.class);
            return v != null;
        });
        check("reading a missing file's view", () -> Files.getFileAttributeView(Path.of("nowhere"),
                BasicFileAttributeView.class).readAttributes());
        check("reading a view of a link", () -> {
            BasicFileAttributeView v = Files.getFileAttributeView(Path.of("lf"), BasicFileAttributeView.class,
                    LinkOption.NOFOLLOW_LINKS);
            return kind(v.readAttributes());
        });
        check("reading a view of a link, following", () -> {
            BasicFileAttributeView v = Files.getFileAttributeView(Path.of("lf"), BasicFileAttributeView.class);
            return kind(v.readAttributes());
        });
        check("a view that is not there", () -> Files.getFileAttributeView(Path.of("f"), CustomView.class));
        check("a null view type", () -> Files.getFileAttributeView(Path.of("f"), null));
        check("a null path for a view", () -> Files.getFileAttributeView(null, BasicFileAttributeView.class));
        check("a null option for a view", () -> Files.getFileAttributeView(Path.of("f"),
                BasicFileAttributeView.class, (LinkOption) null));
        check("a view's set times", () -> {
            Path p = Path.of("viewtimes");
            Files.writeString(p, "x");
            BasicFileAttributeView v = Files.getFileAttributeView(p, BasicFileAttributeView.class);
            v.setTimes(FileTime.fromMillis(1_000_000_000_123L), FileTime.fromMillis(2_000_000_000_456L), null);
            BasicFileAttributes a = v.readAttributes();
            return a.lastModifiedTime() + " " + a.lastAccessTime();
        });
        check("a view's set times, one only", () -> {
            Path p = Path.of("viewtimes");
            BasicFileAttributeView v = Files.getFileAttributeView(p, BasicFileAttributeView.class);
            v.setTimes(FileTime.fromMillis(1_500_000_000_000L), null, null);
            BasicFileAttributes a = v.readAttributes();
            return a.lastModifiedTime() + " " + a.lastAccessTime();
        });
        check("a view's set times, none", () -> {
            Path p = Path.of("viewtimes");
            BasicFileAttributeView v = Files.getFileAttributeView(p, BasicFileAttributeView.class);
            v.setTimes(null, null, null);
            return v.readAttributes().lastModifiedTime();
        });
        check("a view's set times, creation time", () -> {
            Path p = Path.of("viewtimes");
            BasicFileAttributeView v = Files.getFileAttributeView(p, BasicFileAttributeView.class);
            v.setTimes(null, null, FileTime.fromMillis(1_000L));
            return v.readAttributes().lastModifiedTime();
        });
        check("a view's set times on a missing file", () -> {
            Files.getFileAttributeView(Path.of("nowhere"), BasicFileAttributeView.class)
                    .setTimes(FileTime.fromMillis(1_000L), null, null);
            return "set";
        });
        check("a view's set times on a link", () -> {
            Path p = Path.of("lviewtimes");
            Files.writeString(Path.of("lviewtarget"), "x");
            Files.createSymbolicLink(p, Path.of("lviewtarget"));
            Files.getFileAttributeView(p, BasicFileAttributeView.class, LinkOption.NOFOLLOW_LINKS)
                    .setTimes(FileTime.fromMillis(1_100_000_000_000L), FileTime.fromMillis(1_100_000_000_000L), null);
            return Files.getLastModifiedTime(p, LinkOption.NOFOLLOW_LINKS) + " "
                    + (Files.getLastModifiedTime(Path.of("lviewtarget")).toMillis() > 1_200_000_000_000L);
        });
        check("a view's set times on a link, following", () -> {
            Path p = Path.of("lviewtimes");
            Files.getFileAttributeView(p, BasicFileAttributeView.class)
                    .setTimes(FileTime.fromMillis(1_200_000_000_000L), null, null);
            return (Files.getLastModifiedTime(p, LinkOption.NOFOLLOW_LINKS).toMillis() == 1_100_000_000_000L) + " "
                    + Files.getLastModifiedTime(Path.of("lviewtarget"));
        });
    }

    interface CustomView extends FileAttributeView {
    }

    static void strings() throws IOException {
        for (String spec : new String[] { "*", "basic:*", "posix:*", "unix:*", "owner:*", "size", "basic:size",
            "size,lastModifiedTime", "basic:size,isDirectory", "isRegularFile,isDirectory,isSymbolicLink,isOther",
            "posix:permissions,owner,group", "posix:size", "owner:owner", "owner:size", "unix:mode,uid,gid,nlink,ino",
            "unix:size", "unix:ctime", "unix:bogus", "posix:owner", "owner:group", "lastAccessTime", "creationTime", "fileKey", "bogus", "basic:bogus",
            "posix:bogus", "size,bogus", "bogus,size", ",", "", "size,", ",size", "basic:", ":size", "acl:*", "basic:*,size", "*,size", "size,*", "posix:*,permissions", "unix:*,mode", "SIZE",
            "Basic:size", "basic:size,size", "a:b:c" }) {
            for (String name : new String[] { "f", "d", "lf" }) {
                Path p = Path.of(name);
                check("read " + name + " " + spec, () -> sorted(Files.readAttributes(p, spec)));
            }
        }
        check("read nofollow", () -> sorted(Files.readAttributes(Path.of("lf"), "basic:isSymbolicLink,size",
                LinkOption.NOFOLLOW_LINKS)));
        check("read follow", () -> sorted(Files.readAttributes(Path.of("lf"), "basic:isSymbolicLink,size")));
        check("read missing", () -> Files.readAttributes(Path.of("nowhere"), "basic:size"));
        check("read missing, bad name", () -> Files.readAttributes(Path.of("nowhere"), "bogus"));
        check("read null path", () -> Files.readAttributes(null, "size"));
        check("read null spec", () -> Files.readAttributes(Path.of("f"), (String) null));
        check("read null option", () -> Files.readAttributes(Path.of("f"), "size", (LinkOption) null));
        check("map is modifiable", () -> {
            Map<String, Object> m = Files.readAttributes(Path.of("f"), "basic:size");
            m.put("x", 1);
            return m.size();
        });
        for (String name : new String[] { "size", "basic:size", "lastModifiedTime", "isDirectory", "isRegularFile",
            "posix:permissions", "posix:owner", "posix:group", "owner:owner", "unix:mode", "unix:uid", "unix:gid",
            "unix:nlink", "unix:size", "unix:isDirectory", "fileKey", "bogus", "basic:bogus", "posix:bogus", "*",
            "basic:*", "size,isDirectory", "", ":", "basic:", ":size", "SIZE", "a:b:c", "acl:owner" }) {
            check("get " + name, () -> normalize(Files.getAttribute(Path.of("f"), name)));
        }
        for (String name : new String[] { "size,", ",", "owner:*", "acl:*", "acl:", "acl:size", "basic:size:x",
            "unix:*,mode", " size", "owner:size" }) {
            for (String file : new String[] { "f", "nowhere" }) {
                check("get " + file + " [" + name + "]", () -> Files.getAttribute(Path.of(file), name));
            }
        }
        for (String name : new String[] { "size", "*", "size,size", "acl:*", "acl:size", "bogus", "", "basic:", ":size" }) {
            check("get with a null option [" + name + "]",
                    () -> Files.getAttribute(Path.of("f"), name, (LinkOption) null));
        }
        check("get on a link", () -> Files.getAttribute(Path.of("lf"), "isSymbolicLink", LinkOption.NOFOLLOW_LINKS));
        check("get on a link, following", () -> Files.getAttribute(Path.of("lf"), "isSymbolicLink"));
        check("get missing", () -> Files.getAttribute(Path.of("nowhere"), "size"));
        check("get null path", () -> Files.getAttribute(null, "size"));
        check("get null name", () -> Files.getAttribute(Path.of("f"), null));
        check("get null option", () -> Files.getAttribute(Path.of("f"), "size", (LinkOption) null));
    }

    /** Values that vary from run to run are shown as what they are. */
    static Object normalize(Object value) {
        if (value instanceof Set<?> set) {
            List<String> names = new ArrayList<>();
            for (Object o : set) {
                names.add(o.toString());
            }
            return new TreeSet<>(names);
        }
        return value;
    }

    static String sorted(Map<String, Object> map) {
        Map<String, Object> out = new TreeMap<>();
        for (Map.Entry<String, Object> e : map.entrySet()) {
            Object v = normalize(e.getValue());
            String key = e.getKey();
            if (v instanceof FileTime time && key.equals("lastModifiedTime")) {
                v = stamp(time);
            }
            // Values that change from file to file in a way a fixed tree cannot hide.
            if (key.equals("ino") || key.equals("dev") || key.equals("rdev") || key.equals("fileKey")
                    || key.equals("creationTime") || key.equals("lastAccessTime") || key.equals("ctime")) {
                v = v == null ? "null" : v.getClass().getSimpleName().isEmpty() ? "value" : "present";
            }
            out.put(key, v);
        }
        return out.toString();
    }

    static void times() throws IOException {
        Path p = Path.of("timed");
        Files.writeString(p, "x");
        long[][] stamps = { { 0, 0 }, { 981_173_106, 123_456_789 }, { -1, 999_999_999 }, { -100, 500_000_000 },
            { 1, 1 }, { 7_258_118_400L, 0 }, { -2_166_000_000L, 250_000_000 }, { 253_402_300_799L, 999_999_999 },
            { 31_556_889_864_403_199L, 0 }, { -62_135_596_800L, 0 } };
        for (long[] stamp : stamps) {
            FileTime time = FileTime.from(Instant.ofEpochSecond(stamp[0], stamp[1]));
            check("set " + time, () -> {
                Files.setLastModifiedTime(p, time);
                FileTime back = Files.getLastModifiedTime(p);
                return back + " " + back.equals(time) + " " + back.toMillis();
            });
        }
        for (long millis : new long[] { 0, 1, -1, 999, -999, 1_500_000_000_001L, Long.MAX_VALUE, Long.MIN_VALUE,
            Long.MAX_VALUE / 1000, Long.MIN_VALUE / 1000 }) {
            check("set millis " + millis, () -> {
                Files.setLastModifiedTime(p, FileTime.fromMillis(millis));
                return Files.getLastModifiedTime(p) + " " + Files.getLastModifiedTime(p).toMillis();
            });
        }
        check("set on a directory", () -> {
            Files.setLastModifiedTime(Path.of("d"), FileTime.fromMillis(1_000_000_000_000L));
            return Files.getLastModifiedTime(Path.of("d"));
        });
        check("set through a link", () -> {
            Files.setLastModifiedTime(Path.of("lf"), FileTime.fromMillis(1_001_000_000_000L));
            return Files.getLastModifiedTime(Path.of("f")) + " "
                    + Files.getLastModifiedTime(Path.of("lf"), LinkOption.NOFOLLOW_LINKS).equals(
                            Files.getLastModifiedTime(Path.of("f")));
        });
        check("set on a missing file", () -> Files.setLastModifiedTime(Path.of("nowhere"), FileTime.fromMillis(1)));
        check("set on a dangling link", () -> Files.setLastModifiedTime(Path.of("dangling"), FileTime.fromMillis(1)));
        check("set on a link to itself", () -> Files.setLastModifiedTime(Path.of("circle"), FileTime.fromMillis(1)));
        check("set under a file", () -> Files.setLastModifiedTime(Path.of("f/x"), FileTime.fromMillis(1)));
        check("set in a locked directory", () -> Files.setLastModifiedTime(Path.of("locked/f"),
                FileTime.fromMillis(1)));
        check("set on a read-only file", () -> {
            Files.setLastModifiedTime(Path.of("readonly"), FileTime.fromMillis(1_002_000_000_000L));
            return Files.getLastModifiedTime(Path.of("readonly"));
        });
        if (!isRoot()) {
            check("set on a file of another owner", () -> Files.setLastModifiedTime(OF_ROOT, FileTime.fromMillis(1)));
        }
        check("set returns the path", () -> Files.setLastModifiedTime(p, FileTime.fromMillis(5)));
        check("set null path", () -> Files.setLastModifiedTime(null, FileTime.fromMillis(1)));
        check("set null time", () -> Files.setLastModifiedTime(p, null));
        check("get null path", () -> Files.getLastModifiedTime(null));
        check("get null option", () -> Files.getLastModifiedTime(p, (LinkOption) null));
        check("the time of a link", () -> {
            Files.setLastModifiedTime(Path.of("lf"), FileTime.fromMillis(1_003_000_000_000L));
            return Files.getLastModifiedTime(Path.of("lf")) + " "
                    + (Files.getLastModifiedTime(Path.of("lf"), LinkOption.NOFOLLOW_LINKS).toMillis()
                    != 1_003_000_000_000L);
        });
        check("a time written is read by attributes", () -> {
            Files.setLastModifiedTime(p, FileTime.from(Instant.ofEpochSecond(1_234_567_890L, 987_654_321)));
            return Files.readAttributes(p, BasicFileAttributes.class).lastModifiedTime() + " "
                    + Files.getAttribute(p, "lastModifiedTime") + " " + Files.getAttribute(p, "basic:lastModifiedTime");
        });
    }

    static void setting() throws IOException {
        Path p = Path.of("setme");
        Files.writeString(p, "x");
        FileTime when = FileTime.from(Instant.ofEpochSecond(1_400_000_000L, 5));
        String[][] cases = {
            { "lastModifiedTime" }, { "basic:lastModifiedTime" }, { "lastAccessTime" }, { "basic:lastAccessTime" },
            { "creationTime" }, { "basic:creationTime" }, { "posix:lastModifiedTime" }, { "unix:lastModifiedTime" },
            { "size" }, { "basic:size" }, { "isDirectory" }, { "fileKey" }, { "bogus" }, { "basic:bogus" },
            { "posix:permissions" }, { "posix:owner" }, { "posix:group" }, { "owner:owner" }, { "unix:mode" },
            { "unix:uid" }, { "unix:gid" }, { "unix:ctime" }, { "unix:permissions" }, { "*" }, { "basic:*" },
            { "lastModifiedTime,lastAccessTime" }, { "" }, { ":" }, { "a:b" }, { "acl:acl" },
        };
        for (String[] c : cases) {
            String name = c[0];
            check("set " + name + " to a time", () -> {
                Files.setAttribute(p, name, when);
                return Files.getLastModifiedTime(p) + " " + Files.getAttribute(p, "lastAccessTime").equals(when);
            });
        }
        check("set a time to a string", () -> Files.setAttribute(p, "lastModifiedTime", "now"));
        check("set a time to null", () -> Files.setAttribute(p, "lastModifiedTime", null));
        check("set a time to a number", () -> Files.setAttribute(p, "basic:lastAccessTime", 5L));
        check("set permissions", () -> {
            Files.setAttribute(p, "posix:permissions", PosixFilePermissions.fromString("rw-r-----"));
            return PosixFilePermissions.toString(Files.getPosixFilePermissions(p));
        });
        check("set permissions to a string", () -> Files.setAttribute(p, "posix:permissions", "rw-r-----"));
        check("set permissions to a list", () -> Files.setAttribute(p, "posix:permissions",
                java.util.List.of(PosixFilePermission.OWNER_READ)));
        check("set permissions to a set of strings", () -> Files.setAttribute(p, "posix:permissions", Set.of("x")));
        check("set permissions to null", () -> Files.setAttribute(p, "posix:permissions", null));
        check("set mode", () -> {
            Files.setAttribute(p, "unix:mode", 0640);
            return PosixFilePermissions.toString(Files.getPosixFilePermissions(p));
        });
        check("set mode to a long", () -> Files.setAttribute(p, "unix:mode", 0600L));
        check("set mode to a string", () -> Files.setAttribute(p, "unix:mode", "600"));
        check("set mode with file type bits", () -> {
            Files.setAttribute(p, "unix:mode", 0100644);
            return Files.getAttribute(p, "unix:mode");
        });
        check("set mode with special bits", () -> {
            Files.setAttribute(p, "unix:mode", 04755);
            return Files.getAttribute(p, "unix:mode");
        });
        check("set mode back", () -> {
            Files.setAttribute(p, "unix:mode", 0644);
            return Files.getAttribute(p, "unix:mode");
        });
        check("set uid to the uid", () -> {
            Files.setAttribute(p, "unix:uid", Files.getAttribute(p, "unix:uid"));
            return Files.getAttribute(p, "unix:uid");
        });
        check("set gid to the gid", () -> {
            Files.setAttribute(p, "unix:gid", Files.getAttribute(p, "unix:gid"));
            return Files.getAttribute(p, "unix:gid");
        });
        check("set uid to root", () -> Files.setAttribute(p, "unix:uid", 0));
        check("set uid to a string", () -> Files.setAttribute(p, "unix:uid", "0"));
        check("set owner by name", () -> Files.setAttribute(p, "posix:owner", Files.getOwner(p)));
        check("set owner to a string", () -> Files.setAttribute(p, "posix:owner", "root"));
        check("set group", () -> Files.setAttribute(p, "posix:group", Files.readAttributes(p,
                PosixFileAttributes.class).group()));
        check("set group to an owner", () -> Files.setAttribute(p, "posix:group", Files.getOwner(p)));
        check("set a missing file", () -> Files.setAttribute(Path.of("nowhere"), "lastModifiedTime", when));
        check("set through a link", () -> {
            Files.setAttribute(Path.of("lf"), "lastModifiedTime", FileTime.fromMillis(1_000_000_000_000L));
            return Files.getLastModifiedTime(Path.of("f"));
        });
        check("set on a link", () -> {
            Files.setAttribute(Path.of("lf"), "lastModifiedTime", FileTime.fromMillis(1_100_000_000_000L),
                    LinkOption.NOFOLLOW_LINKS);
            return Files.getLastModifiedTime(Path.of("f")) + " "
                    + Files.getLastModifiedTime(Path.of("lf"), LinkOption.NOFOLLOW_LINKS);
        });
        check("set null path", () -> Files.setAttribute(null, "lastModifiedTime", when));
        check("set null name", () -> Files.setAttribute(p, null, when));
        check("set null option", () -> Files.setAttribute(p, "lastModifiedTime", when, (LinkOption) null));
        // Times through a view: negative times and the largest.
        BasicFileAttributeView view = Files.getFileAttributeView(p, BasicFileAttributeView.class);
        long[] seconds = { -1, -100, 0, 1, 1_000_000_000, 253_402_300_799L, 31_556_889_864_403_199L,
            -31_557_014_167_219_200L };
        for (long second : seconds) {
            for (String which : new String[] { "modified", "accessed", "both" }) {
                FileTime time = FileTime.from(Instant.ofEpochSecond(second, 7));
                check("view times " + which + " " + time, () -> {
                    view.setTimes(which.equals("accessed") ? null : time, which.equals("modified") ? null : time, null);
                    BasicFileAttributes a = view.readAttributes();
                    return a.lastModifiedTime() + " " + a.lastAccessTime();
                });
            }
        }
        for (String time : new String[] { "1969-12-31T23:59:59.999999999Z", "1969-12-31T23:59:59Z",
            "1969-12-31T23:59:58.5Z", "1960-01-01T00:00:00Z", "1900-01-01T00:00:00Z", "1969-12-31T23:59:59.999Z",
            "1969-12-31T23:59:59.5Z", "1960-01-01T00:00:00.000000001Z", "1960-01-01T00:00:00.5Z",
            "1900-06-15T12:00:00.000000001Z", "1800-01-01T00:00:00Z", "1700-01-01T00:00:00Z", "1677-09-21T00:12:44Z",
            "1677-09-21T00:12:43Z", "1677-09-21T00:12:43.145224192Z", "1677-09-21T00:12:43.145224191Z",
            "1677-09-21T00:12:42Z", "1600-01-01T00:00:00Z", "0001-01-01T00:00:00Z", "-1000-01-01T00:00:00Z",
            "2262-04-11T23:47:16Z", "2262-04-11T23:47:16.854775807Z", "2262-04-11T23:47:16.854775808Z",
            "2262-04-11T23:47:17Z", "2300-01-01T00:00:00Z", "2500-06-01T12:00:00.25Z", "9999-12-31T23:59:59Z",
            "1970-01-01T00:00:00.000000001Z", "1970-01-01T00:00:00.5Z", "2001-09-09T01:46:40Z" }) {
            FileTime t = FileTime.from(Instant.parse(time));
            check("negative " + time, () -> {
                Files.setLastModifiedTime(p, t);
                return Files.getLastModifiedTime(p);
            });
        }
    }

    static void principals() throws IOException {
        check("set owner to the owner", () -> {
            Path p = Path.of("f");
            UserPrincipal owner = Files.getOwner(p);
            return Files.setOwner(p, owner) + " " + Files.getOwner(p).equals(owner);
        });
        check("set owner to a group", () -> {
            Path p = Path.of("f");
            GroupPrincipal group = Files.readAttributes(p, PosixFileAttributes.class).group();
            return Files.setOwner(p, group);
        });
        check("set group to the group", () -> {
            Path p = Path.of("f");
            PosixFileAttributes a = Files.readAttributes(p, PosixFileAttributes.class);
            PosixFileAttributeView v = Files.getFileAttributeView(p, PosixFileAttributeView.class);
            v.setGroup(a.group());
            return Files.readAttributes(p, PosixFileAttributes.class).group().equals(a.group());
        });
        check("set owner to root", () -> Files.setOwner(Path.of("f"), Files.getOwner(Path.of("/"))));
        check("set group to root", () -> {
            PosixFileAttributeView v = Files.getFileAttributeView(Path.of("f"), PosixFileAttributeView.class);
            v.setGroup(Files.readAttributes(Path.of("/"), PosixFileAttributes.class).group());
            return "set";
        });
        check("set owner on a missing file", () -> Files.setOwner(Path.of("nowhere"), Files.getOwner(Path.of("f"))));
        check("set owner of a link", () -> Files.setOwner(Path.of("lf"), Files.getOwner(Path.of("f"))));
        check("set owner null principal", () -> Files.setOwner(Path.of("f"), null));
        check("set owner null path", () -> Files.setOwner(null, Files.getOwner(Path.of("f"))));
        check("set owner to a stranger", () -> Files.setOwner(Path.of("f"), new UserPrincipal() {
            @Override
            public String getName() {
                return "stranger";
            }
        }));
        check("set group to a stranger", () -> {
            Files.getFileAttributeView(Path.of("f"), PosixFileAttributeView.class).setGroup(new GroupPrincipal() {
                @Override
                public String getName() {
                    return "stranger";
                }
            });
            return "set";
        });
        check("get owner of a missing file", () -> Files.getOwner(Path.of("nowhere")));
        check("get owner of a link", () -> Files.getOwner(Path.of("lf")).equals(Files.getOwner(Path.of("f"))));
        check("get owner of a link, not following", () -> Files.getOwner(Path.of("lf"), LinkOption.NOFOLLOW_LINKS)
                .equals(Files.getOwner(Path.of("f"))));
        check("get owner null path", () -> Files.getOwner(null));
        check("get owner null option", () -> Files.getOwner(Path.of("f"), (LinkOption) null));
        check("the owner's name is the user's", () -> Files.getOwner(Path.of("f")).getName()
                .equals(System.getProperty("user.name")));
    }

    static void fileTime() {
        check("from millis", () -> FileTime.fromMillis(1_500_000_000_123L));
        check("from instant", () -> FileTime.from(Instant.ofEpochSecond(1_500_000_000L, 123_456_789)));
        check("compare", () -> FileTime.fromMillis(1).compareTo(FileTime.fromMillis(2)));
        check("equals other", () -> FileTime.fromMillis(1_000).equals("x"));
        check("toString with fraction", () -> FileTime.from(Instant.ofEpochSecond(1_500_000_000L, 123_456_000)));
        check("toString before 1970", () -> FileTime.from(Instant.ofEpochSecond(-1, 999_999_999)));
    }

    static void permissionSets() {
        check("toString", () -> PosixFilePermissions.toString(Set.of(PosixFilePermission.OWNER_READ,
                PosixFilePermission.GROUP_EXECUTE, PosixFilePermission.OTHERS_WRITE)));
        check("toString of all", () -> PosixFilePermissions.toString(Set.of(PosixFilePermission.values())));
        check("toString of none", () -> PosixFilePermissions.toString(Set.of()));
        check("toString with null", () -> {
            Set<PosixFilePermission> s = new java.util.HashSet<>();
            s.add(null);
            return PosixFilePermissions.toString(s);
        });
        check("toString null", () -> PosixFilePermissions.toString(null));
        for (String text : new String[] { "rwxrwxrwx", "---------", "rwxr-x---", "r--r--r--", "rw-rw-rw-", "rwsr-xr-x",
            "rwxr-xr-t", "rwx", "rwxrwxrwxr", "rwxrwxrwX", "RWXRWXRWX", "rwxrwxrw", "-wxrwxrwx", "r-xrwxrwx", "rwx-wxrwx",
            "rwxrwxrwxx", "", " rwxrwxrw", "rwxrwxrwx ", "wrxrwxrwx", "rwXrwxrwx" }) {
            check("fromString " + text, () -> new TreeSet<>(PosixFilePermissions.fromString(text).stream()
                    .map(Object::toString).toList()));
        }
        check("fromString null", () -> PosixFilePermissions.fromString(null));
        check("a round trip", () -> PosixFilePermissions.toString(PosixFilePermissions.fromString("rwxr-x-w-")));
        check("fromString is modifiable", () -> {
            Set<PosixFilePermission> s = PosixFilePermissions.fromString("rwx------");
            s.add(PosixFilePermission.GROUP_READ);
            return PosixFilePermissions.toString(s);
        });
        check("asFileAttribute", () -> {
            var a = PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rwxr-x---"));
            return a.name() + " " + PosixFilePermissions.toString(a.value());
        });
        check("asFileAttribute is a copy", () -> {
            Set<PosixFilePermission> s = PosixFilePermissions.fromString("rwx------");
            var a = PosixFilePermissions.asFileAttribute(s);
            s.clear();
            return PosixFilePermissions.toString(a.value());
        });
        check("asFileAttribute with null", () -> {
            Set<PosixFilePermission> s = new java.util.HashSet<>();
            s.add(null);
            return PosixFilePermissions.asFileAttribute(s);
        });
        check("asFileAttribute null", () -> PosixFilePermissions.asFileAttribute(null));
        check("the permission names", () -> java.util.Arrays.toString(PosixFilePermission.values()));
        check("a value of", () -> PosixFilePermission.valueOf("GROUP_WRITE").ordinal());
    }
}
