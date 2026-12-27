package brolga.internal;

import java.io.BufferedInputStream;
import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.Objects;

/**
 * Class path resources embedded in the binary, and the static methods that implement
 * {@code Class.getResourceAsStream} and {@code Class.getClassLoader}.
 */
public final class Resources {
    private static ClassLoader system;

    private Resources() {
    }

    private static native int find(byte[] name);

    private static native int size(int index);

    private static native void copy(int index, byte[] out);

    /** The embedded resource with this exact name, or null. */
    public static InputStream open(String name) {
        int index = find(Objects.requireNonNull(name).getBytes(StandardCharsets.UTF_8));
        if (index < 0) {
            return null;
        }
        byte[] bytes = new byte[size(index)];
        copy(index, bytes);
        // What the JVM gives for a resource in a folder, which refuses reads once closed (fixture
        // ResourceStreams).
        return new BufferedInputStream(new ByteArrayInputStream(bytes));
    }

    /** The class path's loader, which every class outside {@code java.*} reports. */
    public static ClassLoader systemClassLoader() {
        if (system == null) {
            system = new ClassLoader() {
            };
        }
        return system;
    }

    private static boolean bootstrap(Class<?> cls) {
        return cls.isPrimitive() || cls.getName().startsWith("java.");
    }

    /** {@code cls.getClassLoader()}: null for the classes the JVM's bootstrap loader defines. */
    public static ClassLoader getClassLoader(Class<?> cls) {
        Class<?> base = cls;
        while (base.getComponentType() != null) {
            base = base.getComponentType();
        }
        return bootstrap(base) ? null : systemClassLoader();
    }

    /**
     * {@code cls.getResourceAsStream(name)}: a name starting with {@code /} is absolute, any
     * other is relative to the class's package. Classes of {@code java.*} see no class path
     * resource, as on the JVM.
     */
    public static InputStream getResourceAsStream(Class<?> cls, String name) {
        Objects.requireNonNull(name);
        Class<?> base = cls;
        while (base.getComponentType() != null) {
            base = base.getComponentType();
        }
        if (name.startsWith("/")) {
            name = name.substring(1);
        } else {
            String className = base.getName();
            int dot = className.lastIndexOf('.');
            if (dot >= 0) {
                name = className.substring(0, dot).replace('.', '/') + "/" + name;
            }
        }
        return bootstrap(base) ? null : open(name);
    }
}
