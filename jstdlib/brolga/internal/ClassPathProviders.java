package brolga.internal;

import com.sun.net.httpserver.spi.HttpServerProvider;
import java.net.ContentHandler;
import java.net.URLStreamHandler;
import java.nio.file.spi.FileTypeDetector;
import java.time.chrono.Chronology;
import java.util.List;
import java.util.Set;

/**
 * Where the library asks for the providers of its own services that the class path lists in
 * {@code META-INF/services} files. This copy finds none, so a program whose class path lists no
 * provider compiles as if the library never asked. When the class path lists one of the services,
 * the compiler replaces this class with one whose methods pass the services' loaders to
 * {@link ListedProviders}.
 */
public final class ClassPathProviders {
    private ClassPathProviders() {
    }

    /** Registers the class path's zone rules providers, in class path order. */
    public static void registerZoneRulesProviders() {
    }

    /** The first class path chronology whose ID or calendar type is {@code id}, or null. */
    public static Chronology chronology(String id) {
        return null;
    }

    /** {@code chronologies}, with every class path chronology added. */
    public static Set<Chronology> addChronologies(Set<Chronology> chronologies) {
        return chronologies;
    }

    /** A new instance of each file type detector, in class path order. */
    public static List<FileTypeDetector> fileTypeDetectors() {
        return List.of();
    }

    /** The handler the class path's providers make for a protocol, or null. */
    public static URLStreamHandler urlStreamHandler(String protocol) {
        return null;
    }

    /** The handler the class path's factories make for a content type, or null. */
    public static ContentHandler contentHandler(String type) {
        return null;
    }

    /** The class path's server provider, the one {@code named} if that is not null, or null. */
    public static HttpServerProvider httpServerProvider(String named) {
        return null;
    }
}
