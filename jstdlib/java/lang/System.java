package java.lang;

import brolga.internal.StandardDescriptors;
import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.Console;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.PrintStream;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Properties;
import brolga.internal.LocaleSupport;
import brolga.internal.NativeLibraries;
import brolga.internal.NativeFiles;
import brolga.internal.StartDirectory;
import brolga.internal.StartupProperties;
import brolga.internal.Threads;

public final class System {
    /**
     * Standard input. The runtime replaces the field for {@link #setIn}, as the JVM does, although
     * Java declares it final.
     */
    public static final InputStream in;

    /** Standard output, encoded in the locale's charset. */
    public static final PrintStream out;

    /** Standard error, encoded in the locale's charset. */
    public static final PrintStream err;

    /** The system properties, built on first use so that startup does not pay for them. */
    private static Properties props;

    /** The environment, read on first use. */
    private static Map<String, String> environment;

    /** Which runtime block {@link #hostStrings} reads. */
    private static final int ENVIRONMENT = 0;
    private static final int HOST_PROPERTIES = 1;

    static {
        Charset charset = charset(localeEncoding());
        in = new BufferedInputStream(new DescriptorInputStream(0));
        // A 128-byte buffer: write(int) bytes reach the descriptor when 128 accumulate, at a
        // newline, or at the next print, write(byte[]) or flush. They are lost at exit.
        out = new PrintStream(new BufferedOutputStream(new DescriptorOutputStream(1), 128), true, charset);
        err = new PrintStream(new BufferedOutputStream(new DescriptorOutputStream(2), 128), true, charset);
    }

    private System() {
    }

    public static native void setIn(InputStream in);

    public static native void setOut(PrintStream out);

    public static native void setErr(PrintStream err);

    /** The terminal, or null when standard input or output is not one. */
    public static Console console() {
        return Console.__jrtSystemConsole();
    }

    public static native long currentTimeMillis();

    public static native long nanoTime();

    public static native void arraycopy(Object src, int srcPos, Object dest, int destPos, int length);

    public static native int identityHashCode(Object x);

    public static String lineSeparator() {
        return "\n";
    }

    public static String getProperty(String key) {
        checkKey(key);
        requireStartFolder(key);
        return props().getProperty(key);
    }

    public static String getProperty(String key, String def) {
        checkKey(key);
        requireStartFolder(key);
        return props().getProperty(key, def);
    }

    // user.dir is missing where the program started in a deleted folder (DeletedStartFolder).
    private static void requireStartFolder(String key) {
        if (key.equals("user.dir") && !props().containsKey(key) && StartDirectory.isUnknown()) {
            throw StartDirectory.unknown();
        }
    }

    public static String setProperty(String key, String value) {
        checkKey(key);
        return (String) props().setProperty(key, value);
    }

    public static String clearProperty(String key) {
        checkKey(key);
        return (String) props().remove(key);
    }

    public static Properties getProperties() {
        return props();
    }

    /** Replaces the properties; {@code null} restores the initial ones. */
    public static void setProperties(Properties props) {
        // Records the start directory before the initial properties can be replaced.
        props();
        System.props = props;
    }

    public static String getenv(String name) {
        Objects.requireNonNull(name);
        return env().get(name);
    }

    public static Map<String, String> getenv() {
        return env();
    }

    private static void checkKey(String key) {
        Objects.requireNonNull(key, "key can't be null");
        if (key.isEmpty()) {
            throw new IllegalArgumentException("key can't be empty");
        }
    }

    private static Properties props() {
        if (props == null) {
            props = initialProperties();
        }
        return props;
    }

    /**
     * The properties the JVM defines on every platform, where this runtime can give them a
     * truthful value. {@code java.home} is absent, because a compiled program has no JDK
     * installation. {@code java.library.path} is not set, although {@code loadLibrary} searches it.
     */
    private static Properties initialProperties() {
        Properties p = new Properties();
        p.setProperty("java.version", BuildJdk.VERSION);
        p.setProperty("java.specification.version", BuildJdk.FEATURE);
        p.setProperty("java.specification.name", "Java Platform API Specification");
        p.setProperty("java.specification.vendor", "Oracle Corporation");
        p.setProperty("java.vm.specification.version", BuildJdk.FEATURE);
        p.setProperty("java.vm.specification.name", "Java Virtual Machine Specification");
        p.setProperty("java.vm.specification.vendor", "Oracle Corporation");
        p.setProperty("java.vm.name", "brolgac");
        p.setProperty("java.vm.vendor", "brolgac");
        p.setProperty("java.vendor", "brolgac");
        p.setProperty("java.class.version", BuildJdk.CLASS_VERSION);
        // A compiled program loads no classes at run time, so its class path is empty.
        p.setProperty("java.class.path", "");
        p.setProperty("java.io.tmpdir", "/tmp");
        p.setProperty("file.separator", "/");
        p.setProperty("path.separator", ":");
        p.setProperty("line.separator", lineSeparator());
        p.setProperty("file.encoding", "UTF-8");
        // These name the locales the environment selects, whatever the program sets later.
        LocaleSupport.Setting display = LocaleSupport.display();
        LocaleSupport.Setting format = LocaleSupport.format();
        setLocalePart(p, "user.language", display.language, format.language);
        setLocalePart(p, "user.script", display.script, format.script);
        setLocalePart(p, "user.country", display.country, format.country);
        setLocalePart(p, "user.variant", display.variant, format.variant);
        String[] host = hostStrings(HOST_PROPERTIES);
        // The first user.dir is the working directory, and a -D option defines another after it.
        String workingDirectory = null;
        for (int i = 0; i < host.length; i += 2) {
            if (workingDirectory == null && host[i].equals("user.dir")) {
                workingDirectory = host[i + 1];
            }
            p.setProperty(host[i], host[i + 1]);
        }
        String userDirectory = p.getProperty("user.dir");
        StartDirectory.set(userDirectory,
                userDirectory != null && !userDirectory.equals(workingDirectory));
        // COMPAT, written exactly so, names the native encoding, and the property says which it is
        // (fixture CharsetProperties).
        String encoding = p.getProperty("file.encoding");
        if ("COMPAT".equals(encoding)) {
            encoding = p.getProperty("native.encoding");
            p.setProperty("file.encoding", encoding);
        }
        String date = p.getProperty("java.properties.date");
        StartupProperties.set(encoding, p.getProperty("java.io.tmpdir"),
                date == null || date.isEmpty() ? null : date);
        return p;
    }

    /** A part the display locale has, and the format locale's where that differs. */
    private static void setLocalePart(Properties p, String key, String display, String format) {
        if (!display.isEmpty()) {
            p.setProperty(key, display);
        }
        if (!format.equals(display)) {
            p.setProperty(key + ".format", format);
        }
    }

    private static Map<String, String> env() {
        if (environment == null) {
            Map<String, String> map = new HashMap<>();
            for (String entry : hostStrings(ENVIRONMENT)) {
                int eq = entry.indexOf('=');
                if (eq > 0) {
                    map.put(entry.substring(0, eq), entry.substring(eq + 1));
                }
            }
            environment = Collections.unmodifiableMap(map);
        }
        return environment;
    }

    /** A runtime block of NUL-terminated strings, decoded in the charset of the host's text. */
    private static String[] hostStrings(int which) {
        // A call with no room returns the length to ask for.
        byte[] block = new byte[fillHost(which, new byte[0])];
        fillHost(which, block);
        Charset charset = charset(hostEncoding());
        List<String> strings = new ArrayList<>();
        int start = 0;
        for (int i = 0; i < block.length; i++) {
            if (block[i] == 0) {
                strings.add(new String(block, start, i - start, charset));
                start = i + 1;
            }
        }
        return strings.toArray(new String[0]);
    }

    private static int fillHost(int which, byte[] buf) {
        return which == ENVIRONMENT ? environmentBlock(buf) : hostPropertiesBlock(buf);
    }

    private static Charset charset(int encoding) {
        return switch (encoding) {
            case 0 -> StandardCharsets.UTF_8;
            case 1 -> StandardCharsets.US_ASCII;
            case 2 -> StandardCharsets.ISO_8859_1;
            case 3 -> brolga.internal.SingleByteCharset.ISO_8859_15;
            default -> throw new AssertionError("the runtime names one of four encodings");
        };
    }

    public static native void exit(int status);

    public static void load(String filename) {
        NativeLibraries.load(filename);
    }

    public static void loadLibrary(String libname) {
        NativeLibraries.loadLibrary(libname);
    }

    public static String mapLibraryName(String libname) {
        return NativeLibraries.mapName(libname);
    }

    public static native void gc();

    /** Writes {@code len} bytes to a descriptor; returns 0, or -1 when the write fails. */
    private static native int writeBytes(int fd, byte[] b, int off, int len);

    /** Reads into {@code b}; returns the count, -1 at end of input, or -1 - errno on failure. */
    private static native int readBytes(int fd, byte[] b, int off, int len);

    /** The charset the locale selects: 0 for UTF-8, 1 for US-ASCII, 2 for ISO-8859-1, 3 for ISO-8859-15. */
    private static native int localeEncoding();

    /**
     * The charset of the environment and the host's properties, by the same numbers: the locale's,
     * and UTF-8 on macOS, where the JVM reads both so in every locale (fixture HostText547).
     */
    private static native int hostEncoding();

    /** Copies the environment block into {@code buf}; returns the block's full length. */
    private static native int environmentBlock(byte[] buf);

    /** Copies the host's properties into {@code buf}; returns the block's full length. */
    private static native int hostPropertiesBlock(byte[] buf);

    /**
     * Reports an exception that escaped {@code main}, as the JVM does: through main's handler or
     * the default one, else printed. In a program that can neither set a handler nor rename a
     * thread, main is still "main" and has no handler.
     */
    private static void __jrtUncaught(Throwable t) {
        if (Threads.uncaughtNeedsThread()) {
            Thread.currentThread().dispatchUncaught(t);
            return;
        }
        try {
            PrintStream stream = err;
            stream.print("Exception in thread \"main\" ");
            t.printStackTrace(stream);
        } catch (Throwable failure) {
            handlerFailed(failure, "main");
        }
    }

    /**
     * Reports on stderr that the handler of an exception that escaped {@code thread} threw
     * {@code failure}. The runtime writes the line without allocating, since the failure may be
     * that the heap is full.
     */
    static native void handlerFailed(Throwable failure, String thread);

    private static final class DescriptorOutputStream extends OutputStream {
        private final int fd;
        private final byte[] one = new byte[1];

        DescriptorOutputStream(int fd) {
            this.fd = fd;
        }

        @Override
        public void write(int b) throws IOException {
            one[0] = (byte) b;
            write(one, 0, 1);
        }

        @Override
        public void write(byte[] b, int off, int len) throws IOException {
            // Plain, as FileOutputStream's: by probe this is what a large bad range throws.
            if (off < 0 || len < 0 || len > b.length - off) {
                throw new IndexOutOfBoundsException();
            }
            if (len > 0 && StandardDescriptors.isClosed(fd)) {
                throw new IOException("Stream Closed");
            }
            if (writeBytes(fd, b, off, len) < 0) {
                throw new IOException("Write error");
            }
        }

        /** Closes the descriptor for every stream on it, so that they fail as on the JVM. */
        @Override
        public void close() throws IOException {
            StandardDescriptors.close(fd);
        }
    }

    private static final class DescriptorInputStream extends InputStream {
        private final int fd;
        private final byte[] one = new byte[1];

        DescriptorInputStream(int fd) {
            this.fd = fd;
        }

        @Override
        public int read() throws IOException {
            int n = read(one, 0, 1);
            return n < 0 ? -1 : one[0] & 0xFF;
        }

        @Override
        public int read(byte[] b, int off, int len) throws IOException {
            Objects.checkFromIndexSize(off, len, b.length);
            int n = readBytes(fd, b, off, len);
            if (n < -1) {
                throw new IOException(NativeFiles.message(-1 - n));
            }
            return n;
        }

        @Override
        public int available() {
            return NativeFiles.available(fd);
        }

        /** Closes the descriptor, so that another stream on it fails too. */
        @Override
        public void close() throws IOException {
            StandardDescriptors.close(fd);
        }
    }

    /** The logger of this name, which forwards to {@code java.util.logging}. */
    public static Logger getLogger(String name) {
        return new brolga.internal.PlatformLogger(name, null);
    }

    /** A logger whose messages are keys of {@code bundle} unless a call passes its own. */
    public static Logger getLogger(String name, java.util.ResourceBundle bundle) {
        return new brolga.internal.PlatformLogger(name, Objects.requireNonNull(bundle));
    }

    public interface Logger {
        /** Severities, which {@code java.util.logging} levels are mapped from. */
        public enum Level {
            ALL(Integer.MIN_VALUE),
            TRACE(400),
            DEBUG(500),
            INFO(800),
            WARNING(900),
            ERROR(1000),
            OFF(Integer.MAX_VALUE);

            private final int severity;

            Level(int severity) {
                this.severity = severity;
            }

            public final String getName() {
                return name();
            }

            public final int getSeverity() {
                return severity;
            }
        }

        String getName();

        boolean isLoggable(Level level);

        default void log(Level level, String msg) {
            log(level, null, msg, (Object[]) null);
        }

        default void log(Level level, java.util.function.Supplier<String> msgSupplier) {
            java.util.Objects.requireNonNull(level);
            java.util.Objects.requireNonNull(msgSupplier);
            if (isLoggable(level)) {
                log(level, null, msgSupplier.get(), (Object[]) null);
            }
        }

        default void log(Level level, Object obj) {
            java.util.Objects.requireNonNull(level);
            java.util.Objects.requireNonNull(obj);
            if (isLoggable(level)) {
                log(level, null, obj.toString(), (Object[]) null);
            }
        }

        default void log(Level level, String msg, Throwable thrown) {
            log(level, null, msg, thrown);
        }

        default void log(Level level, java.util.function.Supplier<String> msgSupplier,
                Throwable thrown) {
            java.util.Objects.requireNonNull(level);
            java.util.Objects.requireNonNull(msgSupplier);
            if (isLoggable(level)) {
                log(level, null, msgSupplier.get(), thrown);
            }
        }

        default void log(Level level, String format, Object... params) {
            log(level, null, format, params);
        }

        void log(Level level, java.util.ResourceBundle bundle, String msg, Throwable thrown);

        void log(Level level, java.util.ResourceBundle bundle, String format, Object... params);
    }
}
