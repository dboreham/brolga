package brolga.internal;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Objects;

/** The shared libraries of C that a program opens while it runs, and the symbols in them. */
public final class NativeLibraries {
    /**
     * The libraries {@code System.load} and {@code loadLibrary} opened, in that order. It is made
     * on first use: a static initializer here would reorder the startup of programs that load
     * nothing.
     */
    private static ArrayList<Long> loaded;

    /** The longest name {@code mapLibraryName} takes. */
    private static final int LONGEST_NAME = 240;

    private NativeLibraries() {
    }

    private static ArrayList<Long> loaded() {
        if (loaded == null) {
            loaded = new ArrayList<>();
        }
        return loaded;
    }

    private static native long open(byte[] path);

    public static native void close(long library);

    private static native long find(long library, byte[] symbol);

    private static native long findStandard(byte[] symbol);

    private static native int lastError(byte[] buffer);

    private static native int canonical(byte[] path, byte[] buffer);

    private static native int searchPath(byte[] buffer);

    private static native boolean dylib();

    /** {@code text} as C reads a string, or null when C cannot: it holds a NUL. */
    private static byte[] cString(String text) {
        if (text.indexOf('\0') >= 0) {
            return null;
        }
        byte[] bytes = text.getBytes(StandardCharsets.UTF_8);
        byte[] terminated = new byte[bytes.length + 1];
        System.arraycopy(bytes, 0, terminated, 0, bytes.length);
        return terminated;
    }

    /** Opens a library by name or path, or returns 0. */
    public static long tryOpen(String path) {
        byte[] name = cString(path);
        return name == null ? 0 : open(name);
    }

    /** The address of {@code name} in {@code library}, or 0. */
    public static long symbol(long library, String name) {
        byte[] symbol = cString(name);
        return symbol == null || symbol.length == 1 ? 0 : find(library, symbol);
    }

    /** The address of {@code name} in the C library and its mathematics library, or 0. */
    public static long standardSymbol(String name) {
        byte[] symbol = cString(Objects.requireNonNull(name));
        return symbol == null || symbol.length == 1 ? 0 : findStandard(symbol);
    }

    public static long loadedSymbol(String name) {
        Objects.requireNonNull(name);
        for (long library : loaded()) {
            long address = symbol(library, name);
            if (address != 0) {
                return address;
            }
        }
        return 0;
    }

    public static String mapName(String name) {
        if (Objects.requireNonNull(name).length() > LONGEST_NAME) {
            throw new IllegalArgumentException("name too long");
        }
        return "lib" + name + (dylib() ? ".dylib" : ".so");
    }

    public static void load(String filename) {
        if (!Objects.requireNonNull(filename).startsWith("/")) {
            throw new UnsatisfiedLinkError("Expecting an absolute path of the library: " + filename);
        }
        String file = canonical(filename);
        if (file == null) {
            throw new UnsatisfiedLinkError("Can't load library: " + filename);
        }
        keep(file);
    }

    public static void loadLibrary(String name) {
        if (Objects.requireNonNull(name).indexOf('/') >= 0) {
            throw new UnsatisfiedLinkError("Directory separator should not appear in library name: " + name);
        }
        String folders = searchPath();
        String file = mapName(name);
        int start = 0;
        while (start <= folders.length()) {
            int colon = folders.indexOf(':', start);
            int end = colon < 0 ? folders.length() : colon;
            String folder = end == start ? "." : folders.substring(start, end);
            String found = canonical(folder + "/" + file);
            if (found != null) {
                keep(found);
                return;
            }
            start = end + 1;
        }
        throw new UnsatisfiedLinkError("no " + name + " in java.library.path: " + folders);
    }

    /** Opens the file at {@code path} for good. */
    private static void keep(String path) {
        long library = tryOpen(path);
        if (library == 0) {
            byte[] message = new byte[1024];
            int length = lastError(message);
            throw new UnsatisfiedLinkError(path + ": " + new String(message, 0, length, StandardCharsets.UTF_8));
        }
        if (!loaded().contains(library)) {
            loaded().add(library);
        }
    }

    /** The absolute path of the file {@code path} names, with no links in it, or null if none. */
    private static String canonical(String path) {
        byte[] name = cString(path);
        if (name == null) {
            return null;
        }
        byte[] resolved = new byte[4096];
        int length = canonical(name, resolved);
        return length < 0 ? null : new String(resolved, 0, length, StandardCharsets.UTF_8);
    }

    /** The folders {@code loadLibrary} looks in: what a JVM calls {@code java.library.path}. */
    private static String searchPath() {
        byte[] buffer = new byte[1024];
        int length = searchPath(buffer);
        if (length > buffer.length) {
            buffer = new byte[length];
            length = searchPath(buffer);
        }
        return new String(buffer, 0, length, StandardCharsets.UTF_8);
    }
}
