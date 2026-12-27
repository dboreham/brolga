package brolga.internal;

import com.sun.net.httpserver.spi.HttpServerProvider;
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
