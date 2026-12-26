package java.nio.file;

import java.io.IOException;
import java.nio.file.attribute.FileTime;
import java.nio.file.attribute.GroupPrincipal;
import java.nio.file.attribute.PosixFilePermission;
import java.nio.file.attribute.UserPrincipal;
import java.util.Collections;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import brolga.internal.NativeFiles;
import brolga.internal.Pieces;

/**
 * Attributes named by text, {@code "view:name,name"}. The views are {@code basic}, {@code posix},
 * {@code unix} and {@code owner}; each includes the names of the view it extends.
 */
final class AttributeStrings {
    private AttributeStrings() {
    }

    private static final String[] BASIC = { "size", "creationTime", "lastAccessTime", "lastModifiedTime", "fileKey",
        "isDirectory", "isRegularFile", "isSymbolicLink", "isOther" };
    private static final String[] POSIX = { "permissions", "owner", "group" };
    private static final String[] UNIX = { "mode", "ino", "dev", "rdev", "nlink", "uid", "gid", "ctime" };
    private static final String[] OWNER = { "owner" };

    /** The view and the names it holds, or null for a view that does not exist. */
    private static String[] names(String view) {
        return switch (view) {
            case "basic" -> BASIC;
            case "posix" -> concat(BASIC, POSIX);
            case "unix" -> concat(concat(BASIC, POSIX), UNIX);
            case "owner" -> OWNER;
            default -> null;
        };
    }

    private static String[] concat(String[] a, String[] b) {
        String[] all = new String[a.length + b.length];
        System.arraycopy(a, 0, all, 0, a.length);
        System.arraycopy(b, 0, all, a.length, b.length);
        return all;
    }

    private static boolean contains(String[] names, String name) {
        for (String candidate : names) {
            if (candidate.equals(name)) {
                return true;
            }
        }
        return false;
    }

    static boolean follows(LinkOption[] options) {
        boolean follow = true;
        for (LinkOption option : options) {
            if (Objects.requireNonNull(option) == LinkOption.NOFOLLOW_LINKS) {
                follow = false;
            }
        }
        return follow;
    }

    private static String[] viewNames(String view) {
        String[] names = names(view);
        if (names == null) {
            throw new UnsupportedOperationException("View '" + view + "' not available");
        }
        return names;
    }

    /** The text before the first colon, or {@code basic} when there is none. */
    private static String viewOf(String attributes) {
        int colon = attributes.indexOf(':');
        if (colon == 0) {
            throw new IllegalArgumentException(attributes);
        }
        return colon < 0 ? "basic" : attributes.substring(0, colon);
    }

    private static String namesOf(String attributes) {
        return attributes.substring(attributes.indexOf(':') + 1);
    }

    static Map<String, Object> read(Path path, String attributes, LinkOption[] options) throws IOException {
        UnixPath.of(path);
        Objects.requireNonNull(attributes);
        String view = viewOf(attributes);
        String[] known = viewNames(view);
        String[] wanted = Pieces.of(namesOf(attributes), ',');
        boolean all = false;
        for (String name : wanted) {
            if (name.equals("*")) {
                all = true;
            } else if (!contains(known, name)) {
                throw new IllegalArgumentException("'" + (view.equals("owner") ? view + ":" + name : name)
                        + "' not recognized");
            }
        }
        boolean follow = follows(options);
        StatAttributes stat = StatAttributes.read(path, follow);
        Map<String, Object> result = new HashMap<>();
        for (String name : all ? known : wanted) {
            result.put(name, value(stat, name));
        }
        return Collections.unmodifiableMap(result);
    }

    private static Object value(StatAttributes stat, String name) {
        return switch (name) {
            case "size" -> stat.size();
            case "creationTime" -> stat.creationTime();
            case "lastAccessTime" -> stat.lastAccessTime();
            case "lastModifiedTime" -> stat.lastModifiedTime();
            case "fileKey" -> stat.fileKey();
            case "isDirectory" -> stat.isDirectory();
            case "isRegularFile" -> stat.isRegularFile();
            case "isSymbolicLink" -> stat.isSymbolicLink();
            case "isOther" -> stat.isOther();
            case "permissions" -> stat.permissions();
            case "owner" -> stat.owner();
            case "group" -> stat.group();
            case "mode" -> stat.mode();
            case "ino" -> stat.inode();
            case "dev" -> stat.device();
            case "rdev" -> stat.value(NativeFiles.ATTR_RDEV);
            case "nlink" -> (int) stat.value(NativeFiles.ATTR_LINKS);
            case "uid" -> (int) stat.value(NativeFiles.ATTR_USER);
            case "gid" -> (int) stat.value(NativeFiles.ATTR_GROUP);
            case "ctime" -> stat.changeTime();
            default -> throw new AssertionError(name);
        };
    }

    /** One attribute. The checks are in the order the JVM's failures show (probe FilesCreateProbe). */
    static Object get(Path path, String attribute, LinkOption[] options) throws IOException {
        UnixPath.of(path);
        // A list or "*" asks for more than one. The JVM refuses either with the whole text, before
        // it looks at the view or the options.
        if (attribute.indexOf('*') >= 0 || attribute.indexOf(',') >= 0) {
            throw new IllegalArgumentException(attribute);
        }
        String view = viewOf(attribute);
        boolean follow = follows(options);
        String[] known = viewNames(view);
        String name = namesOf(attribute);
        if (!contains(known, name)) {
            throw new IllegalArgumentException("'" + (view.equals("owner") ? view + ":" + name : name)
                    + "' not recognized");
        }
        return value(StatAttributes.read(path, follow), name);
    }

    @SuppressWarnings("unchecked")
    static void set(Path path, String attribute, Object value, LinkOption[] options) throws IOException {
        UnixPath.of(path);
        Objects.requireNonNull(attribute);
        boolean follow = follows(options);
        String view = viewOf(attribute);
        String[] known = viewNames(view);
        String name = namesOf(attribute);
        boolean settable = switch (name) {
            case "lastModifiedTime", "lastAccessTime", "creationTime" -> true;
            case "permissions", "owner", "group" -> !view.equals("basic") && (name.equals("owner")
                    || !view.equals("owner"));
            case "mode", "uid", "gid" -> view.equals("unix");
            default -> false;
        };
        if (!settable || !contains(known, name)) {
            throw new IllegalArgumentException("'" + view + ":" + name + "' not recognized");
        }
        switch (name) {
            case "lastModifiedTime" -> AttributeViews.setTimes(path, follow, (FileTime) value, null, null);
            case "lastAccessTime" -> AttributeViews.setTimes(path, follow, null, (FileTime) value, null);
            case "creationTime" -> AttributeViews.setTimes(path, follow, null, null, (FileTime) value);
            // Each element is checked as the mode is made, before the file changes.
            case "permissions" -> AttributeViews.setPermissions(path, follow, (Set<PosixFilePermission>) value);
            case "owner" -> AttributeViews.setOwner(path, follow, (UserPrincipal) value);
            case "group" -> AttributeViews.setGroup(path, follow, (GroupPrincipal) value);
            case "mode" -> AttributeViews.setMode(path, follow, (Integer) value);
            case "uid" -> AttributeViews.setOwnerAndGroup(path, follow, (Integer) value, -1);
            case "gid" -> AttributeViews.setOwnerAndGroup(path, follow, -1, (Integer) value);
            default -> throw new AssertionError(name);
        }
    }
}
