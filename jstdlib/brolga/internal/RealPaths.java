package brolga.internal;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

/** Resolves paths the way {@code File.getCanonicalPath} and {@code Path.toRealPath} do. */
public final class RealPaths {
    private RealPaths() {
    }

    /**
     * The canonical form of {@code absolute}, a normalized absolute path. The longest leading part
     * that exists has its links resolved by the system; the rest is kept, with {@code .} and
     * {@code ..} folded away by name.
     */
    public static String canonical(String absolute) throws IOException {
        int[] errno = new int[1];
        String resolved = NativeFiles.realPath(absolute, errno);
        String head = absolute;
        List<String> rest = new ArrayList<>();
        // The first failure only starts the search for an existing parent. A later one that is
        // not a missing or unreadable parent ends it.
        while (resolved == null) {
            int slash = head.lastIndexOf('/');
            rest.add(0, head.substring(slash + 1));
            if (slash < 0) {
                // A relative path, which only a relative user.dir makes: no part of it exists
                // as an absolute path, so it stays as written.
                head = "";
                resolved = "";
                break;
            }
            head = slash == 0 ? "/" : head.substring(0, slash);
            resolved = NativeFiles.realPath(head, errno);
            if (resolved == null && errno[0] != NativeFiles.ENOENT && errno[0] != NativeFiles.ENOTDIR
                    && errno[0] != NativeFiles.EACCES) {
                throw new IOException(NativeFiles.message(errno[0]));
            }
        }
        StringBuilder out = new StringBuilder(resolved);
        for (String name : rest) {
            if (name.equals(".")) {
                continue;
            }
            if (name.equals("..") && out.length() > 0) {
                int slash = out.lastIndexOf("/");
                out.setLength(slash < 0 ? 0 : Math.max(1, slash));
            } else {
                if (out.length() > 1 || out.length() == 1 && out.charAt(0) != '/') {
                    out.append('/');
                }
                out.append(name);
            }
        }
        return out.toString();
    }

    /**
     * {@code absolute} with its links resolved. A missing or unreadable part is an exception
     * naming {@code reported}.
     */
    public static String real(String absolute, String reported) throws IOException {
        int[] errno = new int[1];
        String resolved = NativeFiles.realPath(absolute, errno);
        if (resolved == null) {
            throw NativeFiles.nioException(errno[0], reported, null);
        }
        return resolved;
    }

    /**
     * {@code absolute}, a normalized absolute path, without following links. A {@code ..} removes
     * the name before it, unless that name is a link or another {@code ..}, because removing it
     * could change the file named. A name is looked up only where that decides what to do with a
     * {@code ..}, and the result once, so an exception names the path being looked up.
     *
     * <p>Where a file is found under another case or Unicode form of its name, the result has the
     * name its folder stores, as {@code Path.toRealPath} asks. A folder on the way that cannot be
     * listed is then an exception, as on the JVM.
     */
    public static String unresolved(String absolute) throws IOException {
        List<String> names = new ArrayList<>();
        long[] attributes = new long[NativeFiles.ATTR_SLOTS];
        for (String name : Pieces.of(absolute, '/')) {
            if (name.isEmpty() || name.equals(".")) {
                continue;
            }
            if (!name.equals("..")) {
                names.add(name);
                continue;
            }
            if (names.isEmpty()) {
                continue;
            }
            boolean keep = names.get(names.size() - 1).equals("..");
            if (!keep) {
                keep = look(names, attributes) == NativeFiles.KIND_SYMLINK;
            }
            if (keep) {
                names.add(name);
            } else {
                names.remove(names.size() - 1);
            }
        }
        if (!names.isEmpty()) {
            look(names, attributes);
        }
        return stored("/" + String.join("/", names));
    }

    private static String stored(String absolute) throws IOException {
        byte[] path = NativeFiles.path(absolute);
        byte[] out = new byte[1024];
        int length = NativeFiles.storedNames(path, out);
        if (length > out.length) {
            out = new byte[length];
            length = NativeFiles.storedNames(path, out);
        }
        if (length == 0) {
            return absolute;
        }
        if (length > 0) {
            return new String(out, 0, length, NativeFiles.pathCharset());
        }
        int end = 0;
        while (end < out.length && out[end] != 0) {
            end++;
        }
        throw NativeFiles.nioException(-length, new String(out, 0, end, NativeFiles.pathCharset()), null);
    }

    /** The kind of what {@code names} spell, without following a last link. */
    private static long look(List<String> names, long[] attributes) throws IOException {
        String path = "/" + String.join("/", names);
        int rc = NativeFiles.attributes(NativeFiles.path(path), 0, attributes);
        if (rc < 0) {
            throw NativeFiles.nioException(-rc, path, null);
        }
        return attributes[NativeFiles.ATTR_KIND];
    }
}
