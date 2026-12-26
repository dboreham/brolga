package brolga.internal.foreign;

import brolga.internal.NativeLibraries;
import java.lang.foreign.AddressLayout;
import java.lang.foreign.Arena;
import java.lang.foreign.FunctionDescriptor;
import java.lang.foreign.GroupLayout;
import java.lang.foreign.Linker;
import java.lang.foreign.MemoryLayout;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.SymbolLookup;
import java.lang.foreign.ValueLayout;
import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodType;
import java.nio.ByteOrder;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/** The linker of the platform's C calling convention. */
public final class NativeLinker implements Linker {
    public static final NativeLinker INSTANCE = new NativeLinker();

    /** The most argument slots a handle may pass to C, a long or double taking two. */
    private static final int MOST_SLOTS = 252;

    private NativeLinker() {
    }

    @Override
    public MethodHandle downcallHandle(MemorySegment address, FunctionDescriptor function, Linker.Option... options) {
        Objects.requireNonNull(address);
        Signature signature = (Signature) Objects.requireNonNull(function);
        Region region = (Region) address;
        if (region.address() == 0) {
            throw nullSymbol(region);
        }
        return handle(region, signature, options);
    }

    /**
     * A stub in {@code arena} that C calls to run {@code target}. ForeignUpcallChecks holds the
     * order of the checks: null arguments, layouts, declared exceptions, options, type, arena.
     */
    @Override
    public MemorySegment upcallStub(MethodHandle target, FunctionDescriptor function, Arena arena,
            Linker.Option... options) {
        Objects.requireNonNull(target);
        Signature signature = (Signature) Objects.requireNonNull(function);
        Objects.requireNonNull(arena);
        boolean passable = true;
        MemoryLayout result = signature.result();
        if (result != null) {
            passable = !check(result) && !(result instanceof AddressLayout);
        }
        for (int i = 0; i < signature.arity(); i++) {
            MemoryLayout argument = signature.argument(i);
            passable &= !check(argument) && !(argument instanceof AddressLayout);
        }
        if (target instanceof DeclaresExceptions declaring) {
            throw new IllegalArgumentException(
                    "Target handle may throw exceptions: " + declaring.__jrtExceptions());
        }
        Objects.requireNonNull(options);
        for (Linker.Option option : options) {
            Objects.requireNonNull(option);
        }
        MethodType type = signature.toMethodType();
        if (!type.equals(target.type())) {
            throw new IllegalArgumentException("Wrong method handle type: " + target.type());
        }
        if (!passable) {
            throw new UnsupportedOperationException(
                    "brolgac does not pass addresses, structs or unions to a callback yet (#379): " + signature);
        }
        if (!(target instanceof Upcallable)) {
            throw new UnsupportedOperationException(
                    "brolgac makes callbacks only of handles of Java methods, not of C functions");
        }
        Lifetime lifetime = (Lifetime) arena.scope();
        lifetime.checkOpen();
        long address = Upcalls.open(target, type.descriptorString());
        if (address == 0) {
            throw new OutOfMemoryError("Unable to make a callback stub");
        }
        lifetime.onClose(() -> Upcalls.close(address));
        return new Region(address, 0, lifetime, false);
    }

    public static MethodHandle unbound(FunctionDescriptor function, Linker.Option[] options) {
        return handle(null, (Signature) Objects.requireNonNull(function), options);
    }

    public static IllegalArgumentException nullSymbol(MemorySegment function) {
        throw new IllegalArgumentException("Symbol is NULL: " + function);
    }

    /**
     * A handle that calls {@code function}, or the function each call passes when that is null.
     * A JVM reports a null array of options first, a bad layout next and a null option last.
     */
    private static MethodHandle handle(Region function, Signature signature, Linker.Option[] options) {
        Objects.requireNonNull(options);
        MemoryLayout result = signature.result();
        boolean group = result != null && check(result);
        for (int i = 0; i < signature.arity(); i++) {
            group |= check(signature.argument(i));
        }
        for (Linker.Option option : options) {
            // No program can make an option, so this is null.
            Objects.requireNonNull(option);
        }
        if (group) {
            throw new UnsupportedOperationException(
                    "brolgac does not pass structs or unions by value yet (#379): " + signature);
        }
        MethodType type = signature.toMethodType();
        int slots = type.parameterCount();
        for (int i = 0; i < type.parameterCount(); i++) {
            if (type.parameterType(i) == long.class || type.parameterType(i) == double.class) {
                slots++;
            }
        }
        if (slots > MOST_SLOTS) {
            // Fewer than a type may have, and a JVM names one more than that here.
            throw new IllegalArgumentException("bad parameter count 256");
        }
        if (function == null) {
            Class<?>[] parameters = new Class<?>[type.parameterCount() + 1];
            parameters[0] = MemorySegment.class;
            for (int i = 1; i < parameters.length; i++) {
                parameters[i] = type.parameterType(i - 1);
            }
            type = MethodType.methodType(type.returnType(), parameters);
        }
        AddressLayout returned = result instanceof AddressLayout address ? address : null;
        return MethodHandle.__jrtDowncall(type, function, returned);
    }

    /**
     * Throws unless C can take or return a value of {@code layout} as it is: a value in the
     * machine's byte order with its natural alignment. Returns whether it is a struct or union,
     * which the caller refuses once every layout has been looked at.
     */
    private static boolean check(MemoryLayout layout) {
        if (layout instanceof GroupLayout) {
            return true;
        }
        if (layout instanceof ValueLayout value && value.byteAlignment() == value.byteSize()
                && value.order() == ByteOrder.nativeOrder()) {
            return false;
        }
        throw new IllegalArgumentException("Unsupported layout: " + layout);
    }

    @Override
    public SymbolLookup defaultLookup() {
        return name -> {
            long address = NativeLibraries.standardSymbol(name);
            return address == 0
                    ? Optional.empty()
                    : Optional.of(new Region(address, 0, Lifetime.GLOBAL, false));
        };
    }

    /** The C types of the platforms here, all of which are LP64. */
    @Override
    public Map<String, MemoryLayout> canonicalLayouts() {
        // tests/probes/CanonicalLayoutsProbe.java: every call on a JVM returns the same map.
        return CanonicalLayouts.BY_NAME;
    }

    /** Apart from the linker, so that only a program that asks for the map links and builds it. */
    private static final class CanonicalLayouts {
        /*
         * CanonicalLayoutsProbe finds that a JVM's map refuses every change, even one with nothing
         * to do, and a null key in a lookup, and that its order differs between runs. Map.ofEntries
         * documents such a map, and Map.of stops at ten pairs.
         *
         * The names are grouped by who decides the width, and sorted within a group. An unsigned
         * type takes the layout of the signed type as wide (Linker's documentation).
         */
        static final Map<String, MemoryLayout> BY_NAME = Map.ofEntries(
                // The platform's ABI decides these: check each of them for a new platform.
                Map.entry("bool", ValueLayout.JAVA_BOOLEAN),
                Map.entry("char", ValueLayout.JAVA_BYTE), // unsigned on Linux aarch64
                Map.entry("double", ValueLayout.JAVA_DOUBLE),
                Map.entry("float", ValueLayout.JAVA_FLOAT),
                Map.entry("int", ValueLayout.JAVA_INT),
                Map.entry("long", ValueLayout.JAVA_LONG), // LP64; 32 bits on Windows
                Map.entry("long long", ValueLayout.JAVA_LONG),
                Map.entry("short", ValueLayout.JAVA_SHORT),
                Map.entry("size_t", ValueLayout.JAVA_LONG), // as wide as a pointer
                Map.entry("void*", ValueLayout.ADDRESS),
                Map.entry("wchar_t", ValueLayout.JAVA_INT), // unsigned on Linux aarch64
                // <stdint.h>: the name says the width.
                Map.entry("int16_t", ValueLayout.JAVA_SHORT),
                Map.entry("int32_t", ValueLayout.JAVA_INT),
                Map.entry("int64_t", ValueLayout.JAVA_LONG),
                Map.entry("int8_t", ValueLayout.JAVA_BYTE),
                // <jni.h>: the JNI specification gives each the width of a Java type, everywhere.
                Map.entry("jboolean", ValueLayout.JAVA_BOOLEAN),
                Map.entry("jbyte", ValueLayout.JAVA_BYTE),
                Map.entry("jchar", ValueLayout.JAVA_CHAR),
                Map.entry("jdouble", ValueLayout.JAVA_DOUBLE),
                Map.entry("jfloat", ValueLayout.JAVA_FLOAT),
                Map.entry("jint", ValueLayout.JAVA_INT),
                Map.entry("jlong", ValueLayout.JAVA_LONG),
                Map.entry("jshort", ValueLayout.JAVA_SHORT));
    }
}
