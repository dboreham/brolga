import java.lang.foreign.*;
import java.lang.invoke.MethodHandle;
import java.nio.file.Path;
import static java.lang.foreign.ValueLayout.*;

// Libraries the program loads, and what finds their symbols.
public class ForeignCallLoading {
    interface Action { Object run() throws Throwable; }

    static void t(String name, Action action) {
        try {
            System.out.println(name + " = " + action.run());
        } catch (NullPointerException e) {
            System.out.println(name + " ! NullPointerException");
        } catch (Throwable e) {
            System.out.println(name + " ! " + e.getClass().getName() + ": " + shown(e.getMessage()));
        }
    }

    /** The message without the folders it lists, where this JVM's build has others than ours. */
    static String shown(String message) {
        int folders = message.indexOf(" in java.library.path: ");
        return folders < 0 || System.getenv("FOREIGN_HIDE_FOLDERS") == null
                ? message
                : message.substring(0, folders);
    }

    static void v(String name, Runnable action) {
        t(name, () -> { action.run(); return "ok"; });
    }

    public static void main(String[] args) throws Throwable {
        String path = System.getenv("FOREIGN_LIB");
        SymbolLookup loaded = SymbolLookup.loaderLookup();
        t("before", () -> loaded.find("counter").isPresent());
        t("standard is not loaded", () -> loaded.find("strlen").isPresent());

        v("load relative", () -> System.load("libforeigncalls.so"));
        v("load missing", () -> System.load("/no/such/library.so"));
        v("load null", () -> System.load(null));
        v("library with a separator", () -> System.loadLibrary("a/b"));
        v("library null", () -> System.loadLibrary(null));
        v("library missing", () -> System.loadLibrary("no_such_library"));
        t("still nothing", () -> loaded.find("counter").isPresent());

        t("map", () -> System.mapLibraryName("abc"));
        t("map empty", () -> System.mapLibraryName(""));
        t("map path", () -> System.mapLibraryName("a/b"));
        t("map null", () -> System.mapLibraryName(null));
        t("map longest", () -> System.mapLibraryName("x".repeat(240)).length());
        t("map too long", () -> System.mapLibraryName("x".repeat(241)));

        v("load", () -> System.load(path));
        v("load again", () -> System.load(path));
        v("load by name", () -> System.loadLibrary("foreigncalls"));
        t("after", () -> loaded.find("counter").isPresent());
        t("made before, after", () -> SymbolLookup.loaderLookup().find("counter").orElseThrow().byteSize());
        t("missing after", () -> loaded.find("no_such_function"));
        t("scope", () -> loaded.find("counter").orElseThrow().scope().equals(Arena.global().scope()));
        t("call", () -> {
            MethodHandle see = Linker.nativeLinker().downcallHandle(
                    loaded.find("see_int").orElseThrow(), FunctionDescriptor.of(JAVA_LONG, JAVA_INT));
            return (long) see.invokeExact(77);
        });
        t("by name", () -> SymbolLookup.libraryLookup("libforeigncalls.so", Arena.global()).find("counter").isPresent());
        t("by relative path", () -> SymbolLookup.libraryLookup(Path.of("libforeigncalls.so"), Arena.global())
                .find("counter").isPresent());
        t("two arenas", () -> {
            Arena first = Arena.ofConfined();
            Arena second = Arena.ofConfined();
            SymbolLookup one = SymbolLookup.libraryLookup(path, first);
            SymbolLookup two = SymbolLookup.libraryLookup(path, second);
            MemorySegment kept = two.findOrThrow("counter");
            first.close();
            MethodHandle counter = Linker.nativeLinker().downcallHandle(kept, FunctionDescriptor.of(JAVA_LONG));
            long before = (long) counter.invokeExact();
            boolean counted = (long) counter.invokeExact() == before + 1;
            second.close();
            return counted;
        });
        t("many opens and closes", () -> {
            int found = 0;
            for (int i = 0; i < 500; i++) {
                try (Arena arena = Arena.ofConfined()) {
                    found += SymbolLookup.libraryLookup("libz.so.1", arena).find("zlibVersion").isPresent() ? 1 : 0;
                }
            }
            return found;
        });
    }
}
