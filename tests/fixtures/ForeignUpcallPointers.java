import java.lang.foreign.*;
import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import static java.lang.foreign.ValueLayout.*;

// Callbacks that take and return addresses.
public class ForeignUpcallPointers {
    static final Linker LINKER = Linker.nativeLinker();
    static final SymbolLookup LIB =
            SymbolLookup.libraryLookup(Path.of(System.getenv("UPCALL_LIB")), Arena.global());
    static final MethodHandles.Lookup LOOKUP = MethodHandles.lookup();

    static final AddressLayout LONG_AT = ADDRESS.withTargetLayout(JAVA_LONG);
    static final FunctionDescriptor PICK = FunctionDescriptor.of(ADDRESS, ADDRESS, ADDRESS);

    record Item(long key, String name) {}

    static MethodHandle down(String name, FunctionDescriptor descriptor) {
        return LINKER.downcallHandle(LIB.find(name).orElseThrow(), descriptor);
    }

    static MethodHandle find(String name, FunctionDescriptor descriptor) throws Exception {
        return LOOKUP.findStatic(ForeignUpcallPointers.class, name, descriptor.toMethodType());
    }

    static MemorySegment stub(String name, FunctionDescriptor descriptor, Arena arena) throws Exception {
        return LINKER.upcallStub(find(name, descriptor), descriptor, arena);
    }

    static int calls;

    // Each comparison keeps the two segments and what it made across a collection.
    static int compare(MemorySegment a, MemorySegment b) {
        Item first = new Item(a.get(JAVA_LONG, 0), "item");
        List<Item> more = new ArrayList<>();
        for (int i = 0; i < 4; i++) {
            more.add(new Item(b.get(JAVA_LONG, 0), "item " + i));
        }
        if (++calls % 7 == 0) {
            System.gc();
        }
        if (a.byteSize() != 8 || b.byteSize() != 8) {
            throw new AssertionError("size " + a.byteSize());
        }
        if (!more.get(3).name().equals("item 3") || first.key() != a.get(JAVA_LONG, 0)) {
            throw new AssertionError("lost an object");
        }
        return Long.compare(first.key(), more.get(3).key());
    }

    static void sort() throws Throwable {
        MemorySegment qsort = LINKER.defaultLookup().find("qsort").orElseThrow();
        MethodHandle sort = LINKER.downcallHandle(qsort,
                FunctionDescriptor.ofVoid(ADDRESS, JAVA_LONG, JAVA_LONG, ADDRESS));
        try (Arena arena = Arena.ofConfined()) {
            int count = 40;
            MemorySegment items = arena.allocate(JAVA_LONG, count);
            for (int i = 0; i < count; i++) {
                items.setAtIndex(JAVA_LONG, i, (i * 37 + 11) % 101);
            }
            Item own = new Item(count, "own " + count);
            MemorySegment by = stub("compare",
                    FunctionDescriptor.of(JAVA_INT, LONG_AT, LONG_AT), arena);
            sort.invokeExact(items, (long) count, 8L, by);
            StringBuilder out = new StringBuilder(own.name()).append(':');
            for (int i = 0; i < count; i++) {
                out.append(' ').append(items.getAtIndex(JAVA_LONG, i));
            }
            System.out.println(out);
        }
    }

    static MemorySegment kept;

    static MemorySegment second(MemorySegment first, MemorySegment second) {
        System.gc();
        kept = second;
        System.out.println(first.byteSize() + " " + second.byteSize() + " " + first.isNative() + " "
                + first.isReadOnly() + " " + (first.scope() == Arena.global().scope()) + " "
                + (second.address() == 0));
        return second;
    }

    static MemorySegment first(MemorySegment first, MemorySegment second) {
        return first;
    }

    static MemorySegment nothing(MemorySegment first, MemorySegment second) {
        return MemorySegment.NULL;
    }

    static Arena closing;

    // A JVM looks neither at the arena of a returned segment nor at its alignment.
    static MemorySegment stale(MemorySegment first, MemorySegment second) {
        closing = Arena.ofConfined();
        MemorySegment gone = closing.allocate(8);
        closing.close();
        return gone;
    }

    static MemorySegment odd(MemorySegment first, MemorySegment second) {
        return first.reinterpret(16).asSlice(1);
    }

    static void pointers() throws Throwable {
        try (Arena arena = Arena.ofConfined()) {
            MethodHandle choose = down("choose",
                    FunctionDescriptor.of(ADDRESS, ADDRESS, ADDRESS, ADDRESS));
            MethodHandle own = down("choose_own", FunctionDescriptor.of(JAVA_LONG, ADDRESS));
            MethodHandle nulls = down("choose_nulls", FunctionDescriptor.of(JAVA_LONG, ADDRESS));
            MemorySegment a = arena.allocateFrom(JAVA_LONG, 1);
            MemorySegment b = arena.allocateFrom(JAVA_LONG, 2);
            var struct = MemoryLayout.structLayout(JAVA_LONG, JAVA_INT, MemoryLayout.paddingLayout(4));
            var bytes = MemoryLayout.sequenceLayout(Long.MAX_VALUE, JAVA_BYTE);
            for (AddressLayout in : new AddressLayout[] {
                    ADDRESS, LONG_AT, ADDRESS.withTargetLayout(struct), ADDRESS.withTargetLayout(bytes) }) {
                var type = FunctionDescriptor.of(ADDRESS.withTargetLayout(JAVA_INT), in, in);
                MemorySegment up = stub("second", type, arena);
                MemorySegment back = (MemorySegment) choose.invokeExact(up, a, b);
                System.out.println((back.address() == b.address()) + " " + back.byteSize());
                System.out.println((long) own.invokeExact(up));
                System.out.println((long) nulls.invokeExact(up));
            }
            // A segment that C passed outlives its callback.
            MemorySegment up = stub("second", PICK, arena);
            MemorySegment back = (MemorySegment) choose.invokeExact(up, a, b);
            System.out.println(kept.reinterpret(8).get(JAVA_LONG, 0) + " " + (back.address() == b.address()));
            System.out.println((long) own.invokeExact(stub("first", PICK, arena)));
            System.out.println((long) nulls.invokeExact(stub("nothing", PICK, arena)));
            MemorySegment gone = (MemorySegment) choose.invokeExact(stub("stale", PICK, arena), a, b);
            System.out.println(gone.address() != 0);
            MemorySegment shifted = (MemorySegment) choose.invokeExact(
                    stub("odd", FunctionDescriptor.of(LONG_AT, ADDRESS, ADDRESS), arena), a, b);
            System.out.println(shifted.address() - a.address());
        }
    }

    static long spread(MemorySegment a, double x, MemorySegment b, long i, MemorySegment c, float y,
            MemorySegment d, long j, MemorySegment e, long k, MemorySegment f, double z,
            MemorySegment g, MemorySegment h) {
        System.gc();
        long sum = 0;
        for (MemorySegment s : new MemorySegment[] {a, b, c, d, e, f, g, h}) {
            sum = sum * 10 + s.get(JAVA_LONG, 0);
        }
        System.out.println(x + " " + i + " " + y + " " + j + " " + k + " " + z);
        return sum;
    }

    static final class Table {
        final String name;

        Table(String name) {
            this.name = name;
        }

        MemorySegment pick(MemorySegment first, MemorySegment second) {
            System.gc();
            System.out.println(name + " " + second.get(JAVA_LONG, 0));
            return second;
        }
    }

    static MemorySegment held(MemorySegment held, MemorySegment first, MemorySegment second) {
        System.gc();
        return held;
    }

    // Only the stub holds the receiver, or the segment, that its handle is bound to.
    static void bound() throws Throwable {
        MethodHandle choose = down("choose", FunctionDescriptor.of(ADDRESS, ADDRESS, ADDRESS, ADDRESS));
        MethodHandle own = down("choose_own", FunctionDescriptor.of(JAVA_LONG, ADDRESS));
        try (Arena arena = Arena.ofConfined()) {
            MethodHandle pick = LOOKUP.findVirtual(Table.class, "pick", PICK.toMethodType());
            var two = FunctionDescriptor.of(ADDRESS, LONG_AT, LONG_AT);
            MemorySegment up = LINKER.upcallStub(pick.bindTo(new Table("table")), two, arena);
            MethodHandle held = LOOKUP.findStatic(ForeignUpcallPointers.class, "held",
                    MethodType.methodType(MemorySegment.class, MemorySegment.class, MemorySegment.class,
                            MemorySegment.class));
            MemorySegment holding = LINKER.upcallStub(
                    held.bindTo(arena.allocateFrom(JAVA_LONG, 333)), PICK, arena);
            for (int i = 0; i < 3; i++) {
                System.gc();
                new Table("other " + i);
                System.out.println((long) own.invokeExact(up));
                System.out.println((long) own.invokeExact(holding));
            }
        }
    }

    public static void main(String[] args) throws Throwable {
        sort();
        pointers();
        var type = FunctionDescriptor.of(JAVA_LONG, LONG_AT, JAVA_DOUBLE, LONG_AT, JAVA_LONG, LONG_AT,
                JAVA_FLOAT, LONG_AT, JAVA_LONG, LONG_AT, JAVA_LONG, LONG_AT, JAVA_DOUBLE, LONG_AT, LONG_AT);
        try (Arena arena = Arena.ofConfined()) {
            System.out.println((long) down("spread", FunctionDescriptor.of(JAVA_LONG, ADDRESS))
                    .invokeExact(stub("spread", type, arena)));
        }
        bound();
    }
}
