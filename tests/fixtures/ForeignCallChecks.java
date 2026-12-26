import java.lang.foreign.*;
import java.lang.invoke.MethodHandle;
import java.lang.invoke.WrongMethodTypeException;
import java.nio.file.Path;
import java.util.*;
import static java.lang.foreign.ValueLayout.*;

// What is checked before C runs, in which order, and what the linker refuses.
public class ForeignCallChecks {
    interface Action { Object run() throws Throwable; }

    static void t(String name, Action action) {
        try {
            System.out.println(name + " = " + mask(String.valueOf(action.run())));
        } catch (NullPointerException e) {
            System.out.println(name + " ! NullPointerException");
        } catch (Throwable e) {
            System.out.println(name + " ! " + e.getClass().getName() + ": " + mask(String.valueOf(e.getMessage())));
        }
    }

    /** Addresses differ from run to run. Small ones, such as 0x0, do not. */
    static String mask(String s) {
        StringBuilder out = new StringBuilder();
        int at = 0;
        while (true) {
            int hex = s.indexOf("0x", at);
            if (hex < 0) {
                return out.append(s.substring(at)).toString();
            }
            int end = hex + 2;
            while (end < s.length() && Character.digit(s.charAt(end), 16) >= 0) {
                end++;
            }
            out.append(s, at, hex).append(end - hex - 2 < 6 ? s.substring(hex, end) : "0xA");
            at = end;
        }
    }

    static void other(Action action, String name) {
        Thread thread = new Thread(() -> t(name, action));
        thread.start();
        try { thread.join(); } catch (InterruptedException e) { throw new AssertionError(e); }
    }

    static final Linker LINKER = Linker.nativeLinker();
    static final SymbolLookup LIB =
            SymbolLookup.libraryLookup(Path.of(System.getenv("FOREIGN_LIB")), Arena.global());

    static final FunctionDescriptor TWO_CELLS = FunctionDescriptor.ofVoid(ADDRESS, ADDRESS);

    static MethodHandle handle(String name, FunctionDescriptor descriptor) {
        return LINKER.downcallHandle(LIB.findOrThrow(name), descriptor);
    }

    static final MethodHandle STRLEN = LINKER.downcallHandle(
            LINKER.defaultLookup().findOrThrow("strlen"), FunctionDescriptor.of(JAVA_LONG, ADDRESS));
    static final MethodHandle COUNTER = handle("counter", FunctionDescriptor.of(JAVA_LONG));

    static long ran() throws Throwable {
        return (long) COUNTER.invokeExact();
    }

    static class Outer$Inner {}
    record Entry(int value) {}

    public static void main(String[] args) throws Throwable {
        types();
        arguments();
        functions();
        linking();
        widths();
        lookups();
    }

    /** A handle called as another type than its own runs nothing. */
    static void types() throws Throwable {
        long before = ran();
        MethodHandle count = handle("count", FunctionDescriptor.ofVoid());
        MethodHandle narrow = handle("narrow", FunctionDescriptor.of(JAVA_INT, JAVA_INT));
        t("result", () -> (int) count.invokeExact());
        t("discarded", () -> { narrow.invokeExact(1); return "ran"; });
        t("object result", () -> { Object o = narrow.invokeExact(1); return o; });
        t("boxed argument", () -> (int) narrow.invokeExact(Integer.valueOf(1)));
        t("long argument", () -> (int) narrow.invokeExact(1L));
        t("byte argument", () -> (int) narrow.invokeExact((byte) 1));
        t("null argument", () -> (int) narrow.invokeExact((Object) null));
        t("null literal", () -> (int) narrow.invokeExact(null));
        t("more arguments", () -> (int) narrow.invokeExact(1, 2));
        t("no arguments", () -> (int) narrow.invokeExact());
        t("classes", () -> { narrow.invokeExact(new Outer$Inner(), new Entry(1), new Entry[0], new int[0][]); return "ran"; });
        t("anonymous", () -> { narrow.invokeExact(new Object() {}); return "ran"; });
        t("object for a segment", () -> { Object s = MemorySegment.NULL; return (long) STRLEN.invokeExact(s); });
        t("string for a segment", () -> (long) STRLEN.invokeExact("abc"));
        t("closed arena and wrong type", () -> {
            Arena arena = Arena.ofConfined();
            MemorySegment text = arena.allocateFrom("x");
            arena.close();
            return (int) STRLEN.invokeExact(text);
        });
        t("null handle", () -> { MethodHandle none = null; return (int) none.invokeExact(1); });
        System.out.println("ran " + (ran() - before - 1));
    }

    static void arguments() throws Throwable {
        MethodHandle bump = handle("bump", FunctionDescriptor.ofVoid(ADDRESS));
        MethodHandle two = handle("put_long", FunctionDescriptor.ofVoid(ADDRESS, ADDRESS));
        Arena open = Arena.ofConfined();
        MemorySegment cell = open.allocate(JAVA_LONG);
        Arena closed = Arena.ofConfined();
        MemorySegment gone = closed.allocate(JAVA_LONG);
        closed.close();
        t("closed", () -> { bump.invokeExact(gone); return "ran"; });
        t("closed slice", () -> { bump.invokeExact(gone.asSlice(4)); return "ran"; });
        t("closed length", () -> (long) STRLEN.invokeExact(gone));
        t("null segment", () -> { bump.invokeExact((MemorySegment) null); return "ran"; });
        other(() -> { bump.invokeExact(cell); return "ran"; }, "confined to another thread");
        other(() -> { bump.invokeExact(gone); return "ran"; }, "closed and confined to another thread");
        t("null then closed", () -> { two.invokeExact((MemorySegment) null, gone); return "ran"; });
        t("closed then null", () -> { two.invokeExact(gone, (MemorySegment) null); return "ran"; });
        t("second closed", () -> { two.invokeExact(cell, gone); return "ran"; });
        t("cell untouched", () -> cell.get(JAVA_LONG, 0));
        t("shared from another thread", () -> {
            try (Arena shared = Arena.ofShared()) {
                MemorySegment block = shared.allocate(JAVA_INT);
                other(() -> { bump.invokeExact(block); return "ran"; }, "  there");
                return block.get(JAVA_INT, 0);
            }
        });
        t("global from another thread", () -> {
            MemorySegment block = Arena.global().allocate(JAVA_INT);
            other(() -> { bump.invokeExact(block); return "ran"; }, "  there");
            return block.get(JAVA_INT, 0);
        });
        // The arena closes while a later argument is evaluated, after an earlier one was read.
        t("closed between arguments", () -> {
            Arena arena = Arena.ofConfined();
            MemorySegment block = arena.allocate(JAVA_LONG);
            two.invokeExact(block, closeAndAllocate(arena));
            return "ran";
        });
        open.close();
    }

    static MemorySegment closeAndAllocate(Arena arena) {
        arena.close();
        return Arena.global().allocate(JAVA_LONG);
    }

    static void functions() throws Throwable {
        FunctionDescriptor takesAddress = FunctionDescriptor.ofVoid(ADDRESS);
        MethodHandle any = LINKER.downcallHandle(takesAddress);
        MemorySegment bump = LIB.findOrThrow("bump");
        Arena closed = Arena.ofConfined();
        SymbolLookup gone = SymbolLookup.libraryLookup(Path.of(System.getenv("FOREIGN_LIB")), closed);
        MemorySegment symbol = gone.findOrThrow("counter");
        MemorySegment stale = closed.allocate(JAVA_INT);
        t("symbol scope is the arena", () -> symbol.scope().equals(stale.scope()));
        MethodHandle bound = LINKER.downcallHandle(symbol, FunctionDescriptor.of(JAVA_LONG));
        MethodHandle unbound = LINKER.downcallHandle(FunctionDescriptor.of(JAVA_LONG));
        t("before close", () -> (long) bound.invokeExact() > 0);
        other(() -> (long) bound.invokeExact(), "found function on a thread");
        closed.close();
        t("function closed", () -> (long) bound.invokeExact());
        t("function closed, passed", () -> (long) unbound.invokeExact(symbol));
        t("null function", () -> { any.invokeExact((MemorySegment) null, stale); return "ran"; });
        t("zero function", () -> { any.invokeExact(MemorySegment.NULL, stale); return "ran"; });
        t("zero function, closed argument", () -> { any.invokeExact(MemorySegment.NULL.asSlice(0), stale); return "ran"; });
        t("function before argument", () -> { any.invokeExact(bump, stale); return "ran"; });
        Arena confined = Arena.ofConfined();
        SymbolLookup mine = SymbolLookup.libraryLookup(Path.of(System.getenv("FOREIGN_LIB")), confined);
        MemorySegment counter = mine.findOrThrow("counter");
        MethodHandle held = LINKER.downcallHandle(counter, FunctionDescriptor.of(JAVA_LONG));
        other(() -> (long) held.invokeExact(), "function confined to another thread");
        other(() -> (long) unbound.invokeExact(counter), "passed function confined to another thread");
        confined.close();
    }

    static void linking() {
        MemorySegment strlen = LINKER.defaultLookup().findOrThrow("strlen");
        FunctionDescriptor good = FunctionDescriptor.of(JAVA_LONG, ADDRESS);
        FunctionDescriptor padded = FunctionDescriptor.of(JAVA_INT, MemoryLayout.sequenceLayout(2, JAVA_INT));
        t("sequence argument", () -> LINKER.downcallHandle(strlen, padded));
        t("sequence result", () -> LINKER.downcallHandle(strlen, FunctionDescriptor.of(MemoryLayout.sequenceLayout(2, JAVA_INT))));
        t("result first", () -> LINKER.downcallHandle(FunctionDescriptor.of(JAVA_INT.withByteAlignment(1), JAVA_INT.withByteAlignment(8))));
        t("under-aligned", () -> LINKER.downcallHandle(FunctionDescriptor.ofVoid(JAVA_INT.withByteAlignment(1))));
        t("over-aligned", () -> LINKER.downcallHandle(FunctionDescriptor.ofVoid(JAVA_INT.withByteAlignment(8))));
        t("other order", () -> LINKER.downcallHandle(FunctionDescriptor.ofVoid(JAVA_INT.withOrder(java.nio.ByteOrder.BIG_ENDIAN))));
        t("other order, one byte", () -> LINKER.downcallHandle(FunctionDescriptor.ofVoid(JAVA_BYTE.withOrder(java.nio.ByteOrder.BIG_ENDIAN))));
        t("under-aligned address", () -> LINKER.downcallHandle(FunctionDescriptor.ofVoid(ADDRESS.withByteAlignment(1))));
        t("named", () -> LINKER.downcallHandle(FunctionDescriptor.ofVoid(JAVA_INT.withName("x"))).type());
        t("zero address", () -> LINKER.downcallHandle(MemorySegment.NULL, good));
        t("zero address before layouts", () -> LINKER.downcallHandle(MemorySegment.NULL, padded));
        t("null address", () -> LINKER.downcallHandle((MemorySegment) null, good));
        t("null descriptor", () -> LINKER.downcallHandle(strlen, null));
        t("null descriptor, unbound", () -> LINKER.downcallHandle((FunctionDescriptor) null));
        t("null options", () -> LINKER.downcallHandle(strlen, good, (Linker.Option[]) null));
        t("null options before layouts", () -> LINKER.downcallHandle(strlen, padded, (Linker.Option[]) null));
        t("null option", () -> LINKER.downcallHandle(strlen, good, (Linker.Option) null));
        t("layouts before a null option", () -> LINKER.downcallHandle(strlen, padded, (Linker.Option) null));
        t("closed function still links", () -> {
            Arena arena = Arena.ofConfined();
            MemorySegment block = arena.allocate(8);
            arena.close();
            return LINKER.downcallHandle(block, good).type();
        });
    }

    /** A type takes 255 argument slots and a handle 252, a long or double taking two. */
    static void widths() {
        MemorySegment abs = LINKER.defaultLookup().findOrThrow("abs");
        int[][] shapes = {{0, 252}, {0, 253}, {0, 255}, {0, 256}, {126, 0}, {126, 1}, {127, 0}, {128, 0}, {130, 0},
                {100, 52}, {100, 53}, {100, 56}, {100, 200}};
        for (int[] shape : shapes) {
            MemoryLayout[] layouts = new MemoryLayout[shape[0] + shape[1]];
            for (int i = 0; i < layouts.length; i++) {
                layouts[i] = i < shape[0] ? JAVA_DOUBLE : JAVA_INT;
            }
            FunctionDescriptor wide = FunctionDescriptor.ofVoid(layouts);
            String name = shape[0] + " doubles and " + shape[1] + " ints";
            t("type of " + name, () -> wide.toMethodType().parameterCount());
            t("bound " + name, () -> LINKER.downcallHandle(abs, wide).type().parameterCount());
            t("unbound " + name, () -> LINKER.downcallHandle(wide).type().parameterCount());
        }
    }

    static void lookups() throws Throwable {
        SymbolLookup standard = LINKER.defaultLookup();
        t("missing", () -> standard.find("no_such_function"));
        t("missing or throw", () -> standard.findOrThrow("no_such_function"));
        t("empty", () -> standard.find(""));
        t("zero byte", () -> standard.find("str\0len"));
        t("null name", () -> standard.find(null));
        t("math", () -> standard.find("sqrt").isPresent());
        t("own library not standard", () -> standard.find("counter").isPresent());
        t("own library", () -> LIB.find("counter").isPresent());
        t("missing from a library", () -> LIB.find("no_such_function"));
        t("or", () -> LIB.or(standard).find("strlen").isPresent() + " " + standard.or(LIB).find("counter").isPresent()
                + " " + LIB.or(standard).find("no_such_function").isPresent());
        t("or null", () -> LIB.or(null));
        t("own lookup", () -> {
            SymbolLookup zero = name -> Optional.of(MemorySegment.NULL);
            return zero.findOrThrow("x").address() + " " + zero.or(LIB).find("counter").orElseThrow().address();
        });
        t("missing library", () -> SymbolLookup.libraryLookup("libno_such_library.so", Arena.global()));
        t("missing path", () -> SymbolLookup.libraryLookup(Path.of("no_such_library.so"), Arena.global()));
        t("missing absolute path", () -> SymbolLookup.libraryLookup(Path.of("/no/such/library.so"), Arena.global()));
        t("any program symbol", () -> SymbolLookup.libraryLookup("", Arena.global()).find("strlen").isPresent());
        t("null name of library", () -> SymbolLookup.libraryLookup((String) null, Arena.global()));
        t("null path", () -> SymbolLookup.libraryLookup((Path) null, Arena.global()));
        t("null arena", () -> SymbolLookup.libraryLookup("libc.so.6", null));
        Arena closed = Arena.ofConfined();
        SymbolLookup gone = SymbolLookup.libraryLookup(Path.of(System.getenv("FOREIGN_LIB")), closed);
        t("open lookup", () -> gone.find("counter").isPresent());
        other(() -> gone.find("counter"), "find from another thread");
        other(() -> gone.find("no_such_function"), "miss from another thread");
        closed.close();
        t("find after close", () -> gone.find("counter"));
        t("library on closed arena", () -> SymbolLookup.libraryLookup(Path.of(System.getenv("FOREIGN_LIB")), closed));
        t("missing library on closed arena", () -> SymbolLookup.libraryLookup("libno_such_library.so", closed));
    }
}
