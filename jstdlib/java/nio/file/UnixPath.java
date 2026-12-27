package java.nio.file;

import java.io.IOException;
import java.net.URI;
import java.net.URISyntaxException;
import java.net.URLDecoder;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Objects;
import brolga.internal.FileUris;
import brolga.internal.NativeFiles;
import brolga.internal.Pieces;
import brolga.internal.RealPaths;
import brolga.internal.StartDirectory;

/**
 * A path held as its normalized text: no repeated or trailing `/`. The empty path has one empty
 * name; the root has none.
 */
final class UnixPath implements Path {
    private static final String HEX_DIGITS = "0123456789ABCDEF";

    private final String path;
    private String[] names;

    private UnixPath(String path) {
        this.path = path;
    }

    /*
     * A path is a root or none, then names, and its text writes each once with one '/' between
     * names. The names are the non-empty stretches between the '/'s of all the strings: where one
     * string ends and the next begins parts two names as a '/' does.
     */
    static UnixPath of(String first, String... more) {
        // One string already in that form is the text as it stands.
        String text = more.length == 0 && isPathText(first) ? first : pathText(first, more);
        // Both refusals wait until every string has been read: a null one comes first (probe
        // LastFactsBeside, Path.of("\0", (String) null)). A NUL comes before an unmappable
        // character wherever each stands (LastFactsBeside, U+D800 then a NUL), and the two show
        // different inputs (LastFacts, "a\0//b" with "c/", and "a//" then U+DC00 and "/").
        if (text.indexOf('\0') >= 0) {
            throw new InvalidPathException(asGiven(first, more), "Nul character not allowed");
        }
        if (!NativeFiles.encodable(text)) {
            throw new InvalidPathException(text, "Malformed input or input contains unmappable characters");
        }
        return new UnixPath(text);
    }

    /** The path a {@code file:} URI names; no other scheme has a file system here. */
    static UnixPath ofUri(URI uri) {
        String scheme = uri.getScheme();
        if (scheme == null) {
            throw new IllegalArgumentException("Missing scheme");
        }
        if (!scheme.equalsIgnoreCase("file")) {
            throw new FileSystemNotFoundException("Provider \"" + scheme + "\" not installed");
        }
        if (uri.isOpaque()) {
            throw new IllegalArgumentException("URI is not hierarchical");
        }
        String path = FileUris.path(uri);
        // A URI written with an empty authority is read from its raw path (fixtures UriConversions
        // and PathFromUriBytes); the other forms keep what URI decoded.
        if (uri.toString().startsWith("file:///")) {
            String raw = uri.getRawPath();
            refuseUnescaped(raw);
            path = textOfEscapes(raw);
        }
        return of(path);
    }

    /**
     * The text that the bytes of a raw ASCII path spell in the charset of file names. Refuses bytes
     * that would come back changed, where a JVM keeps them (test PathFromUriNotText).
     */
    private static String textOfEscapes(String raw) {
        // ISO-8859-1 gives each byte its own char. '+' would read as a blank, which it is not here.
        byte[] bytes = URLDecoder.decode(raw.replace("+", "%2B"), StandardCharsets.ISO_8859_1)
                .getBytes(StandardCharsets.ISO_8859_1);
        Charset charset = NativeFiles.pathCharset();
        String text = new String(bytes, charset);
        if (!Arrays.equals(text.getBytes(charset), bytes)) {
            throw new IllegalArgumentException(
                    "Escaped bytes are not " + charset.name() + " text, so a path cannot hold them");
        }
        return text;
    }

    /** Refuses a char outside ASCII or an escaped NUL, whichever stands first. */
    private static void refuseUnescaped(String raw) {
        int nul = raw.indexOf("%00");
        int end = nul < 0 ? raw.length() : nul;
        for (int i = 0; i < end; i++) {
            if (raw.charAt(i) >= 0x80) {
                throw new IllegalArgumentException("Bad escape");
            }
        }
        if (nul >= 0) {
            throw new IllegalArgumentException("Nul character not allowed");
        }
    }

    private static boolean isPathText(String s) {
        return !s.contains("//") && (s.length() < 2 || !s.endsWith("/"));
    }

    private static String pathText(String first, String[] more) {
        StringBuilder text = new StringBuilder();
        addNames(text, first);
        for (String s : more) {
            addNames(text, s);
        }
        return text.toString();
    }

    /** Writes the names in {@code s} after what {@code text} holds, and the root if {@code s} starts the path with one. */
    private static void addNames(StringBuilder text, String s) {
        int length = s.length();
        // Nothing is written so far only if every earlier string was empty.
        if (text.length() == 0 && length > 0 && s.charAt(0) == '/') {
            text.append('/');
        }
        int start = 0;
        while (start < length) {
            int slash = s.indexOf('/', start);
            int end = slash < 0 ? length : slash;
            if (end > start) {
                if (text.length() > 0 && text.charAt(text.length() - 1) != '/') {
                    text.append('/');
                }
                text.append(s, start, end);
            }
            start = end + 1;
        }
    }

    /** The non-empty strings joined and otherwise untouched, which a refusal for a NUL shows. */
    private static String asGiven(String first, String[] more) {
        List<String> parts = new ArrayList<>();
        if (!first.isEmpty()) {
            parts.add(first);
        }
        for (String s : more) {
            if (!s.isEmpty()) {
                parts.add(s);
            }
        }
        return String.join("/", parts);
    }

    /**
     * The bytes system calls use. The empty path names the folder relative paths start from,
     * which is the working directory unless a {@code -Duser.dir} option named another.
     */
    byte[] systemPath() {
        if (!isAbsolute() && StartDirectory.redirected()) {
            return NativeFiles.path(((UnixPath) toAbsolutePath()).path);
        }
        return NativeFiles.path(path.isEmpty() ? "." : path);
    }

    private String[] names() {
        if (names == null) {
            if (path.equals("/")) {
                names = new String[0];
            } else {
                // The text has no trailing '/', so no name is dropped from the end.
                names = Pieces.of(isAbsolute() ? path.substring(1) : path, '/');
            }
        }
        return names;
    }

    private static UnixPath join(boolean absolute, List<String> parts) {
        return new UnixPath((absolute ? "/" : "") + String.join("/", parts));
    }

    /** {@code path} as a path of this file system. A program's own {@code Path} class is refused. */
    static UnixPath of(Path path) {
        if (Objects.requireNonNull(path) instanceof UnixPath unix) {
            return unix;
        }
        throw new ProviderMismatchException();
    }

    @Override
    public boolean isAbsolute() {
        return path.startsWith("/");
    }

    @Override
    public FileSystem getFileSystem() {
        return FileSystems.getDefault();
    }

    @Override
    public Path getRoot() {
        return isAbsolute() ? new UnixPath("/") : null;
    }

    @Override
    public Path getFileName() {
        String[] n = names();
        if (n.length == 0) {
            return null;
        }
        if (n.length == 1 && !isAbsolute()) {
            return this;
        }
        return new UnixPath(n[n.length - 1]);
    }

    @Override
    public Path getParent() {
        String[] n = names();
        if (n.length == 0) {
            return null;
        }
        if (n.length == 1) {
            return getRoot();
        }
        int slash = path.lastIndexOf('/');
        return new UnixPath(slash == 0 ? "/" : path.substring(0, slash));
    }

    @Override
    public int getNameCount() {
        return names().length;
    }

    @Override
    public Path getName(int index) {
        String[] n = names();
        if (index < 0 || index >= n.length) {
            throw new IllegalArgumentException();
        }
        return new UnixPath(n[index]);
    }

    @Override
    public Path subpath(int beginIndex, int endIndex) {
        String[] n = names();
        if (beginIndex < 0 || beginIndex >= n.length || endIndex > n.length || beginIndex >= endIndex) {
            throw new IllegalArgumentException();
        }
        return join(false, List.of(n).subList(beginIndex, endIndex));
    }

    @Override
    public boolean startsWith(Path other) {
        if (!(Objects.requireNonNull(other) instanceof UnixPath that) || that.isAbsolute() != isAbsolute()) {
            return false;
        }
        String[] mine = names();
        String[] theirs = that.names();
        if (theirs.length > mine.length) {
            return false;
        }
        for (int i = 0; i < theirs.length; i++) {
            if (!theirs[i].equals(mine[i])) {
                return false;
            }
        }
        return true;
    }

    @Override
    public boolean endsWith(Path other) {
        if (!(Objects.requireNonNull(other) instanceof UnixPath that)) {
            return false;
        }
        if (that.isAbsolute()) {
            return equals(that);
        }
        String[] mine = names();
        String[] theirs = that.names();
        if (theirs.length > mine.length) {
            return false;
        }
        int offset = mine.length - theirs.length;
        for (int i = 0; i < theirs.length; i++) {
            if (!theirs[i].equals(mine[offset + i])) {
                return false;
            }
        }
        return true;
    }

    @Override
    public Path normalize() {
        List<String> kept = new ArrayList<>();
        for (String name : names()) {
            if (name.isEmpty() || name.equals(".")) {
                continue;
            }
            if (name.equals("..")) {
                if (!kept.isEmpty() && !kept.get(kept.size() - 1).equals("..")) {
                    kept.remove(kept.size() - 1);
                    continue;
                }
                if (isAbsolute()) {
                    continue;
                }
            }
            kept.add(name);
        }
        return join(isAbsolute(), kept);
    }

    @Override
    public Path relativize(Path other) {
        UnixPath that = of(other);
        if (isAbsolute() != that.isAbsolute()) {
            throw new IllegalArgumentException("'other' is different type of Path");
        }
        if (path.isEmpty()) {
            return that;
        }
        UnixPath base = (UnixPath) normalize();
        UnixPath target = (UnixPath) that.normalize();
        String[] from = base.path.isEmpty() ? new String[0] : base.names();
        String[] to = target.path.isEmpty() ? new String[0] : target.names();
        int common = 0;
        while (common < from.length && common < to.length && from[common].equals(to[common])) {
            common++;
        }
        List<String> result = new ArrayList<>();
        for (int i = common; i < from.length; i++) {
            if (from[i].equals("..")) {
                throw new IllegalArgumentException("Unable to compute relative  path from "
                        + path + " to " + that.path);
            }
            result.add("..");
        }
        for (int i = common; i < to.length; i++) {
            result.add(to[i]);
        }
        return join(false, result);
    }

    @Override
    public Path resolve(Path other) {
        UnixPath that = of(other);
        if (that.isAbsolute() || path.isEmpty()) {
            return that;
        }
        if (that.path.isEmpty()) {
            return this;
        }
        return new UnixPath(path.equals("/") ? "/" + that.path : path + "/" + that.path);
    }

    @Override
    public Path toAbsolutePath() {
        if (isAbsolute()) {
            return this;
        }
        return of(StartDirectory.path()).resolve(this);
    }

    @Override
    public Path toRealPath(LinkOption... options) throws IOException {
        boolean follow = true;
        for (LinkOption option : options) {
            if (Objects.requireNonNull(option) == LinkOption.NOFOLLOW_LINKS) {
                follow = false;
            }
        }
        UnixPath absolute = (UnixPath) toAbsolutePath();
        return new UnixPath(follow
                ? RealPaths.real(absolute.path, path)
                : RealPaths.unresolved(absolute.path));
    }

    /**
     * The {@code file:} URI of the absolute path, its bytes escaped where the path component does
     * not allow them as they are, ending in {@code /} when it names a directory.
     */
    @Override
    public URI toUri() {
        // java.net.URI's constructor knows what a path may hold, but takes text, and the bytes of
        // a name need not be UTF-8. So each byte goes in as one char: an ASCII byte as itself,
        // which the constructor quotes where needed, and any other 0x100 higher, among letters,
        // which it leaves alone.
        byte[] bytes = ((UnixPath) toAbsolutePath()).bytes();
        char[] standIns = new char[bytes.length];
        for (int i = 0; i < bytes.length; i++) {
            int b = bytes[i] & 0xff;
            standIns[i] = (char) (b < 0x80 ? b : 0x100 + b);
        }
        String quoted;
        try {
            quoted = new URI("file", null, new String(standIns), null).getRawPath();
        } catch (URISyntaxException e) {
            throw new AssertionError(e);
        }
        // The empty authority is written out, as in file:/// (fixture UriFiles).
        StringBuilder text = new StringBuilder("file://");
        for (int i = 0; i < quoted.length(); i++) {
            char c = quoted.charAt(i);
            if (c < 0x80) {
                text.append(c);
            } else {
                // The byte is 0x80 or more, so it has two hexadecimal digits.
                int value = c - 0x100;
                text.append('%').append(HEX_DIGITS.charAt(value >> 4)).append(HEX_DIGITS.charAt(value & 0xF));
            }
        }
        // The file system is asked about the path as it was given, which can be examined where the
        // absolute one is too long (fixture UriFiles). A failure means no slash.
        long[] attributes = new long[NativeFiles.ATTR_SLOTS];
        if (NativeFiles.status(systemPath(), true, attributes) == 0
                && attributes[NativeFiles.ATTR_KIND] == NativeFiles.KIND_DIRECTORY
                && text.charAt(text.length() - 1) != '/') {
            text.append('/');
        }
        return URI.create(text.toString());
    }

    private byte[] bytes() {
        return path.getBytes(NativeFiles.pathCharset());
    }

    @Override
    public int compareTo(Path other) {
        byte[] mine = bytes();
        byte[] theirs = ((UnixPath) Objects.requireNonNull(other)).bytes();
        int n = Math.min(mine.length, theirs.length);
        for (int i = 0; i < n; i++) {
            int a = mine[i] & 0xff;
            int b = theirs[i] & 0xff;
            if (a != b) {
                return a - b;
            }
        }
        return mine.length - theirs.length;
    }

    @Override
    public boolean equals(Object other) {
        return other instanceof UnixPath that && path.equals(that.path);
    }

    /** Computed over the encoded bytes, as the JVM computes it. */
    @Override
    public int hashCode() {
        int h = 0;
        for (byte b : bytes()) {
            h = 31 * h + (b & 0xff);
        }
        return h;
    }

    @Override
    public String toString() {
        return path;
    }
}
