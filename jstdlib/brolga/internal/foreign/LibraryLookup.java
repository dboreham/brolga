package brolga.internal.foreign;

import brolga.internal.NativeLibraries;
import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.SymbolLookup;
import java.util.Objects;
import java.util.Optional;

/** The symbols of one library, which is unloaded when its arena closes. */
public final class LibraryLookup implements SymbolLookup {
    private final long library;
    private final Lifetime lifetime;

    private LibraryLookup(long library, Lifetime lifetime) {
        this.library = library;
        this.lifetime = lifetime;
    }

    /** Opens {@code path}, which a message calls {@code shown}, until {@code arena} closes. */
    public static SymbolLookup open(String shown, String path, Arena arena) {
        Objects.requireNonNull(arena);
        long library = NativeLibraries.tryOpen(path);
        if (library == 0) {
            throw new IllegalArgumentException("Cannot open library: " + shown);
        }
        Lifetime lifetime = (Lifetime) arena.scope();
        // The thread and the lifetime are checked last, as on a JVM, so a failure unloads again.
        boolean kept = false;
        try {
            lifetime.checkOpen();
            lifetime.onClose(() -> NativeLibraries.close(library));
            kept = true;
        } finally {
            if (!kept) {
                NativeLibraries.close(library);
            }
        }
        return new LibraryLookup(library, lifetime);
    }

    /** The symbols of the libraries that {@code System.load} and {@code loadLibrary} opened. */
    public static SymbolLookup loaded() {
        return name -> {
            long address = NativeLibraries.loadedSymbol(name);
            return address == 0
                    ? Optional.empty()
                    : Optional.of(new Region(address, 0, Lifetime.GLOBAL, false));
        };
    }

    @Override
    public Optional<MemorySegment> find(String name) {
        Objects.requireNonNull(name);
        // The library of a closed arena may be unloaded, and only loading it again, which runs its
        // constructors and destructors, would tell which names it had. So every name is refused.
        if (!lifetime.isAlive()) {
            lifetime.checkOpen();
        }
        long address = NativeLibraries.symbol(library, name);
        if (address == 0) {
            return Optional.empty();
        }
        lifetime.checkOpen();
        return Optional.of(new Region(address, 0, lifetime, false));
    }
}
