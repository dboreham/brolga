package java.lang.foreign;

import brolga.internal.foreign.LibraryLookup;
import java.nio.file.Path;
import java.util.NoSuchElementException;
import java.util.Objects;
import java.util.Optional;

/** Finds the address of a function or variable of a C library by its name. */
@FunctionalInterface
public interface SymbolLookup {
    Optional<MemorySegment> find(String name);

    default MemorySegment findOrThrow(String name) {
        Optional<MemorySegment> found = find(name);
        if (found.isEmpty()) {
            throw new NoSuchElementException("Symbol not found: " + name);
        }
        return found.get();
    }

    default SymbolLookup or(SymbolLookup other) {
        Objects.requireNonNull(other);
        return name -> {
            Optional<MemorySegment> first = find(name);
            return first.isPresent() ? first : other.find(name);
        };
    }

    static SymbolLookup libraryLookup(String name, Arena arena) {
        Objects.requireNonNull(name);
        return LibraryLookup.open(name, name, arena);
    }

    static SymbolLookup libraryLookup(Path path, Arena arena) {
        return LibraryLookup.open(path.toString(), path.toAbsolutePath().toString(), arena);
    }

    static SymbolLookup loaderLookup() {
        return LibraryLookup.loaded();
    }
}
