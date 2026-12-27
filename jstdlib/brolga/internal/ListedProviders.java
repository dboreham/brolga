package brolga.internal;

import brolga.internal.net.ContentTypes;
import com.sun.net.httpserver.spi.HttpServerProvider;
import java.net.ContentHandler;
import java.net.ContentHandlerFactory;
import java.net.URLStreamHandler;
import java.net.spi.URLStreamHandlerProvider;
import java.nio.file.spi.FileTypeDetector;
import java.time.chrono.Chronology;
import java.time.zone.ZoneRulesProvider;
import java.util.ArrayList;
import java.util.List;
import java.util.ServiceLoader;
import java.util.Set;

/**
 * The work behind {@link ClassPathProviders} when the class path lists providers. Only the class the
 * compiler generates in place of {@code ClassPathProviders} calls these methods, each with a new
 * loader over the listed providers, which is empty when the class path lists only other
 * services. A loader instantiates its providers as it is iterated, so
 * every chronology lookup makes new instances, as the JVM does.
 */
public final class ListedProviders {
    private ListedProviders() {
    }

    public static void registerZoneRulesProviders(ServiceLoader<ZoneRulesProvider> listed) {
        for (ZoneRulesProvider provider : listed) {
            ZoneRulesProvider.registerProvider(provider);
        }
    }

    public static Chronology chronology(ServiceLoader<Chronology> listed, String id) {
        for (Chronology chronology : listed) {
            if (id.equals(chronology.getId()) || id.equals(chronology.getCalendarType())) {
                return chronology;
            }
        }
        return null;
    }

    public static Set<Chronology> addChronologies(ServiceLoader<Chronology> listed, Set<Chronology> chronologies) {
        for (Chronology chronology : listed) {
            chronologies.add(chronology);
        }
        return chronologies;
    }

    public static List<FileTypeDetector> fileTypeDetectors(ServiceLoader<FileTypeDetector> listed) {
        List<FileTypeDetector> detectors = new ArrayList<>();
        for (FileTypeDetector detector : listed) {
            detectors.add(detector);
        }
        return detectors;
    }

    /** Whether a URL handler provider is being asked, which must not ask for another. */
    private static final ThreadLocal<Boolean> ASKING = new ThreadLocal<>();

    public static URLStreamHandler urlStreamHandler(
            ServiceLoader<URLStreamHandlerProvider> listed, String protocol) {
        if (ASKING.get() != null) {
            throw new Error("Circular loading of URL stream handler providers detected");
        }
        ASKING.set(true);
        try {
            for (URLStreamHandlerProvider provider : listed) {
                URLStreamHandler handler = provider.createURLStreamHandler(protocol);
                if (handler != null) {
                    return handler;
                }
            }
            return null;
        } finally {
            ASKING.remove();
        }
    }

    /** Null when no factory is listed, {@link ContentTypes#DECLINED} when all return null. */
    public static ContentHandler contentHandler(
            ServiceLoader<ContentHandlerFactory> listed, String type) {
        ContentHandler none = null;
        for (ContentHandlerFactory factory : listed) {
            ContentHandler handler = factory.createContentHandler(type);
            if (handler != null) {
                return handler;
            }
            none = ContentTypes.DECLINED;
        }
        return none;
    }

    /** The first provider, or the one of the name the system property gave. */
    public static HttpServerProvider httpServerProvider(
            ServiceLoader<HttpServerProvider> listed, String named) {
        if (named == null) {
            for (HttpServerProvider provider : listed) {
                return provider;
            }
            return null;
        }
        for (ServiceLoader.Provider<HttpServerProvider> provider : listed.stream().toList()) {
            if (provider.type().getName().equals(named)) {
                return provider.get();
            }
        }
        return null;
    }
}
