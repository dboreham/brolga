import java.lang.foreign.*;
import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodType;
import java.nio.file.Path;
import java.util.*;
import static java.lang.foreign.ValueLayout.*;

// Calls to C: what a handle is, what it takes and gives back, and what a descriptor says.
public class ForeignCalls {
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

    static final Linker LINKER = Linker.nativeLinker();
    static final SymbolLookup LIB =
            SymbolLookup.libraryLookup(Path.of(System.getenv("FOREIGN_LIB")), Arena.global());

    static final MethodHandle STRLEN = LINKER.downcallHandle(
            LINKER.defaultLookup().find("strlen").orElseThrow(),
            FunctionDescriptor.of(JAVA_LONG, ADDRESS));

    static MethodHandle handle(String name, FunctionDescriptor descriptor) {
        return LINKER.downcallHandle(LIB.find(name).orElseThrow(), descriptor);
    }

    public static void main(String[] args) throws Throwable {
        linker();
        descriptors();
        methodTypes();
        calls();
        narrow();
        extensions();
        pointers();
    }

    // C reads the whole register, or stack slot, that a narrow argument came in. A JVM fills its
    // low 32 bits, by the sign for a byte and a short and with zeros for a char and a boolean,
    // and leaves anything above. Apple's convention for arm64 gives a narrow argument on the stack
    // only the bytes of its own size. The other bytes of the slot are unspecified there and differ
    // from run to run, so they are not compared.
    static void extensions() {
        boolean packed = System.getProperty("os.name").startsWith("Mac");
        int[] values = {-1, -128, 127, 1, -32768, 32767, 0x1234fedc, 0x12345681, 0};
        for (ValueLayout layout : new ValueLayout[] {JAVA_BYTE, JAVA_SHORT, JAVA_CHAR, JAVA_BOOLEAN}) {
            MethodHandle first = handle("whole", FunctionDescriptor.of(JAVA_LONG, layout));
            MethodHandle stacked = handle("whole_on_stack", FunctionDescriptor.of(JAVA_LONG,
                    JAVA_LONG, JAVA_LONG, JAVA_LONG, JAVA_LONG, JAVA_LONG, JAVA_LONG, JAVA_LONG, JAVA_LONG, layout));
            int ofArgument = packed ? (1 << 8 * (int) layout.byteSize()) - 1 : -1;
            for (int value : values) {
                t("whole " + layout + " " + value, () -> {
                    long a, b;
                    if (layout == JAVA_BYTE) {
                        a = (long) first.invokeExact((byte) value);
                        b = (long) stacked.invokeExact(-1L, -1L, -1L, -1L, -1L, -1L, -1L, -1L, (byte) value);
                    } else if (layout == JAVA_SHORT) {
                        a = (long) first.invokeExact((short) value);
                        b = (long) stacked.invokeExact(-1L, -1L, -1L, -1L, -1L, -1L, -1L, -1L, (short) value);
                    } else if (layout == JAVA_CHAR) {
                        a = (long) first.invokeExact((char) value);
                        b = (long) stacked.invokeExact(-1L, -1L, -1L, -1L, -1L, -1L, -1L, -1L, (char) value);
                    } else {
                        a = (long) first.invokeExact(value != 0);
                        b = (long) stacked.invokeExact(-1L, -1L, -1L, -1L, -1L, -1L, -1L, -1L, value != 0);
                    }
                    return Integer.toHexString((int) a) + " " + Integer.toHexString((int) b & ofArgument);
                });
            }
        }
    }

    static void linker() {
        t("one linker", () -> LINKER == Linker.nativeLinker());
        t("layouts", () -> new TreeMap<>(LINKER.canonicalLayouts()));
        t("layouts fixed", () -> LINKER.canonicalLayouts().put("x", JAVA_INT));
        layouts();
        t("strlen size", () -> LINKER.defaultLookup().find("strlen").orElseThrow().byteSize());
        t("strlen scope", () -> LINKER.defaultLookup().find("strlen").orElseThrow().scope()
                .equals(Arena.global().scope()));
        t("same symbol", () -> LINKER.defaultLookup().find("strlen")
                .equals(LINKER.defaultLookup().find("strlen")));
        t("cos", () -> {
            MethodHandle cos = LINKER.downcallHandle(
                    LINKER.defaultLookup().findOrThrow("cos"), FunctionDescriptor.of(JAVA_DOUBLE, JAVA_DOUBLE));
            return (double) cos.invokeExact(0.0);
        });
    }

    // One map for every call, which refuses a null and every change, even one with nothing to do.
    static void layouts() {
        Map<String, MemoryLayout> map = LINKER.canonicalLayouts();
        t("layouts once", () -> map == Linker.nativeLinker().canonicalLayouts());
        t("layouts missing", () -> map.get("unsigned int"));
        t("layouts get null", () -> map.get(null));
        t("layouts get or default null", () -> map.getOrDefault(null, JAVA_INT));
        t("layouts has null key", () -> map.containsKey(null));
        t("layouts has null value", () -> map.containsValue(null));
        t("layouts remove absent", () -> map.remove("x"));
        t("layouts remove present", () -> map.remove("int"));
        t("layouts put all of none", () -> { map.putAll(Map.of()); return "done"; });
        t("layouts compute present", () -> map.computeIfAbsent("int", name -> JAVA_INT));
        t("layouts clear", () -> { map.clear(); return "done"; });
        // The class alone: here the message of an entry of any Map.ofEntries map is not a JVM's.
        t("layouts entry", () -> {
            try {
                return map.entrySet().iterator().next().setValue(JAVA_INT);
            } catch (UnsupportedOperationException e) {
                return "refused";
            }
        });
        t("layouts iterator", () -> {
            Iterator<String> names = map.keySet().iterator();
            names.next();
            names.remove();
            return "done";
        });
        t("layouts copy", () -> Map.copyOf(map) == map);
    }

    static void descriptors() {
        FunctionDescriptor d = FunctionDescriptor.of(JAVA_LONG, ADDRESS, JAVA_BOOLEAN);
        FunctionDescriptor v = FunctionDescriptor.ofVoid();
        t("of", () -> d);
        t("ofVoid", () -> v);
        t("return", () -> d.returnLayout());
        t("no return", () -> v.returnLayout());
        t("arguments", () -> d.argumentLayouts());
        t("arguments fixed", () -> d.argumentLayouts().add(JAVA_INT));
        t("change", () -> d.changeReturnLayout(JAVA_INT));
        t("drop", () -> d.dropReturnLayout());
        t("append", () -> v.appendArgumentLayouts(JAVA_INT, JAVA_FLOAT));
        t("append none", () -> d.appendArgumentLayouts());
        t("insert", () -> d.insertArgumentLayouts(1, JAVA_SHORT, JAVA_CHAR));
        t("insert end", () -> d.insertArgumentLayouts(2, JAVA_BYTE));
        t("insert -1", () -> d.insertArgumentLayouts(-1, JAVA_BYTE));
        t("insert 3", () -> d.insertArgumentLayouts(3, JAVA_BYTE));
        t("type", () -> d.toMethodType());
        t("type void", () -> v.toMethodType());
        t("type struct", () -> FunctionDescriptor.of(MemoryLayout.structLayout(JAVA_INT), ADDRESS).toMethodType());
        t("equal", () -> d.equals(FunctionDescriptor.of(JAVA_LONG, ADDRESS, JAVA_BOOLEAN)));
        t("equal hash", () -> d.hashCode() == FunctionDescriptor.of(JAVA_LONG, ADDRESS, JAVA_BOOLEAN).hashCode());
        t("other return", () -> d.equals(d.dropReturnLayout()));
        t("other arguments", () -> d.equals(d.appendArgumentLayouts(JAVA_INT)));
        t("other", () -> d.equals("x"));
        t("padding argument", () -> FunctionDescriptor.of(JAVA_INT, MemoryLayout.paddingLayout(4)));
        t("padding return", () -> FunctionDescriptor.of(MemoryLayout.paddingLayout(4)));
        t("padding appended", () -> v.appendArgumentLayouts(MemoryLayout.paddingLayout(4)));
        t("null return", () -> FunctionDescriptor.of(null));
        t("null argument", () -> FunctionDescriptor.ofVoid(JAVA_INT, null));
        t("null array", () -> FunctionDescriptor.ofVoid((MemoryLayout[]) null));
        t("null change", () -> d.changeReturnLayout(null));
    }

    static class Outer$Inner {}

    static void methodTypes() {
        t("void", () -> MethodType.methodType(void.class));
        t("one", () -> MethodType.methodType(long.class, String.class));
        t("two", () -> MethodType.methodType(int.class, String[].class, Outer$Inner.class));
        t("varargs", () -> MethodType.methodType(boolean.class, char.class, short.class, byte.class));
        t("array", () -> MethodType.methodType(float.class, new Class<?>[] {double.class, Map.Entry[].class}));
        t("list", () -> MethodType.methodType(MemorySegment.class, List.of(int.class, long.class)));
        t("from type", () -> MethodType.methodType(void.class, MethodType.methodType(int.class, long.class)));
        t("same", () -> MethodType.methodType(int.class, long.class) == MethodType.methodType(int.class, new Class<?>[] {long.class}));
        t("equal", () -> MethodType.methodType(int.class).equals(MethodType.methodType(long.class)));
        MethodType type = MethodType.methodType(int.class, long.class, String.class);
        t("return type", () -> type.returnType());
        t("count", () -> type.parameterCount());
        t("parameter", () -> type.parameterType(1));
        t("parameter 2", () -> type.parameterType(2).getName());
        t("list of parameters", () -> type.parameterList());
        t("array of parameters", () -> {
            Class<?>[] parameters = type.parameterArray();
            parameters[0] = null;
            return type.parameterType(0);
        });
        t("list fixed", () -> type.parameterList().add(int.class));
        t("descriptor", () -> type.descriptorString());
        t("old name", () -> type.toMethodDescriptorString());
        t("void parameter", () -> MethodType.methodType(int.class, void.class));
        t("null return", () -> MethodType.methodType(null));
        t("null parameter", () -> MethodType.methodType(int.class, (Class<?>) null));
    }

    static void calls() {
        t("handle", () -> STRLEN);
        t("handle type", () -> STRLEN.type());
        t("strlen", () -> {
            try (Arena arena = Arena.ofConfined()) {
                return (long) STRLEN.invokeExact(arena.allocateFrom("hello, C"));
            }
        });
        t("strlen of a slice", () -> {
            try (Arena arena = Arena.ofConfined()) {
                return (long) STRLEN.invokeExact(arena.allocateFrom("hello, C").asSlice(7));
            }
        });
        t("unbound", () -> {
            MethodHandle any = LINKER.downcallHandle(FunctionDescriptor.of(JAVA_LONG, ADDRESS));
            System.out.println("  " + any.type() + " " + any);
            try (Arena arena = Arena.ofShared()) {
                MemorySegment strlen = LINKER.defaultLookup().findOrThrow("strlen");
                return (long) any.invokeExact(strlen, arena.allocateFrom("by address"));
            }
        });
        t("unbound without arguments", () -> {
            MethodHandle any = LINKER.downcallHandle(FunctionDescriptor.of(JAVA_LONG));
            MemorySegment counter = LIB.findOrThrow("counter");
            long first = (long) any.invokeExact(counter);
            long second = (long) any.invokeExact(counter);
            return second - first;
        });
        t("void", () -> {
            MethodHandle count = handle("count", FunctionDescriptor.ofVoid());
            MethodHandle counter = handle("counter", FunctionDescriptor.of(JAVA_LONG));
            long before = (long) counter.invokeExact();
            count.invokeExact();
            count.invokeExact();
            return (long) counter.invokeExact() - before;
        });
        t("writes native memory", () -> {
            MethodHandle put = handle("put_long", FunctionDescriptor.ofVoid(ADDRESS, JAVA_LONG));
            try (Arena arena = Arena.ofConfined()) {
                MemorySegment cell = arena.allocate(JAVA_LONG);
                put.invokeExact(cell, 1234567890123L);
                return cell.get(JAVA_LONG, 0);
            }
        });
        t("handles from data", () -> {
            StringBuilder out = new StringBuilder();
            ValueLayout[] layouts = {JAVA_INT, JAVA_LONG};
            for (ValueLayout layout : layouts) {
                MethodHandle echo = handle("see_int", FunctionDescriptor.of(layout, layout));
                out.append(echo.type()).append(' ');
            }
            return out;
        });
    }

    static void narrow() {
        int[] values = {0, 1, 2, 127, 128, 255, 256, 257, 0x7fff, 0x8000, 0xffff, 0x10000, 0x12345680, -1, -128, -129};
        MethodHandle z = handle("narrow", FunctionDescriptor.of(JAVA_BOOLEAN, JAVA_INT));
        MethodHandle b = handle("narrow", FunctionDescriptor.of(JAVA_BYTE, JAVA_INT));
        MethodHandle s = handle("narrow", FunctionDescriptor.of(JAVA_SHORT, JAVA_INT));
        MethodHandle c = handle("narrow", FunctionDescriptor.of(JAVA_CHAR, JAVA_INT));
        for (int value : values) {
            t("narrow " + value, () -> {
                boolean flag = (boolean) z.invokeExact(value);
                byte small = (byte) b.invokeExact(value);
                short half = (short) s.invokeExact(value);
                char letter = (char) c.invokeExact(value);
                // Widened, so that bits above a result's own would show.
                int wide = small + 0 + half * 0;
                return flag + " " + (flag ? 1 : 0) + " " + small + " " + half + " " + (int) letter + " " + (wide == small);
            });
        }
        t("byte arrives extended", () -> {
            MethodHandle see = handle("see_int", FunctionDescriptor.of(JAVA_LONG, JAVA_BYTE));
            return (long) see.invokeExact((byte) -2);
        });
        t("short arrives extended", () -> {
            MethodHandle see = handle("see_int", FunctionDescriptor.of(JAVA_LONG, JAVA_SHORT));
            return (long) see.invokeExact((short) -3);
        });
        t("char arrives extended", () -> {
            MethodHandle see = handle("see_int", FunctionDescriptor.of(JAVA_LONG, JAVA_CHAR));
            return (long) see.invokeExact((char) 65535);
        });
        t("boolean arrives as one", () -> {
            MethodHandle see = handle("see_int", FunctionDescriptor.of(JAVA_LONG, JAVA_BOOLEAN));
            return (long) see.invokeExact(true) * 10 + (long) see.invokeExact(false);
        });
    }

    static void pointers() {
        t("returned", () -> {
            MethodHandle answer = handle("answer_pointer", FunctionDescriptor.of(ADDRESS));
            MemorySegment pointer = (MemorySegment) answer.invokeExact();
            System.out.println("  " + mask(pointer.toString()) + " " + pointer.isNative() + " " + pointer.isReadOnly()
                    + " " + pointer.scope().equals(Arena.global().scope()));
            return pointer.get(JAVA_INT, 0);
        });
        t("returned with a target", () -> {
            MethodHandle answer = handle("answer_pointer", FunctionDescriptor.of(ADDRESS.withTargetLayout(JAVA_INT)));
            MemorySegment pointer = (MemorySegment) answer.invokeExact();
            return pointer.byteSize() + " " + pointer.get(JAVA_INT, 0);
        });
        t("null", () -> {
            MethodHandle none = handle("nothing", FunctionDescriptor.of(ADDRESS));
            MemorySegment pointer = (MemorySegment) none.invokeExact();
            return pointer.address() + " " + pointer.byteSize() + " " + pointer.equals(MemorySegment.NULL);
        });
        t("null with a target", () -> {
            MethodHandle none = handle("nothing", FunctionDescriptor.of(ADDRESS.withTargetLayout(JAVA_INT)));
            MemorySegment pointer = (MemorySegment) none.invokeExact();
            return pointer.address() + " " + pointer.byteSize();
        });
        t("misaligned", () -> {
            MethodHandle three = handle("number_three", FunctionDescriptor.of(ADDRESS.withTargetLayout(JAVA_INT)));
            MemorySegment pointer = (MemorySegment) three.invokeExact();
            return pointer.address();
        });
        t("round trip", () -> {
            MethodHandle echo = handle("echo_pointer", FunctionDescriptor.of(ADDRESS, ADDRESS));
            try (Arena arena = Arena.ofConfined()) {
                MemorySegment block = arena.allocate(8);
                MemorySegment back = (MemorySegment) echo.invokeExact(block);
                return (back.address() == block.address()) + " " + back.byteSize();
            }
        });
        t("null passed", () -> {
            MethodHandle where = handle("address_of", FunctionDescriptor.of(JAVA_LONG, ADDRESS));
            return (long) where.invokeExact(MemorySegment.NULL);
        });
        t("number passed", () -> {
            MethodHandle as = handle("echo_pointer", FunctionDescriptor.of(ADDRESS, JAVA_LONG));
            MethodHandle where = handle("address_of", FunctionDescriptor.of(JAVA_LONG, ADDRESS));
            return (long) where.invokeExact((MemorySegment) as.invokeExact(12345L));
        });
        t("empty slice of NULL", () -> {
            MethodHandle where = handle("address_of", FunctionDescriptor.of(JAVA_LONG, ADDRESS));
            return (long) where.invokeExact(MemorySegment.NULL.asSlice(0));
        });
    }
}
