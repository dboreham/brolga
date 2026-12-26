package java.lang.foreign;

import brolga.internal.foreign.NativeLinker;
import java.lang.invoke.MethodHandle;
import java.util.Map;

/** Calls C functions under the platform's C calling convention. */
public interface Linker {
    static Linker nativeLinker() {
        return NativeLinker.INSTANCE;
    }

    MethodHandle downcallHandle(MemorySegment address, FunctionDescriptor function, Option... options);

    default MethodHandle downcallHandle(FunctionDescriptor function, Option... options) {
        return NativeLinker.unbound(function, options);
    }

    MemorySegment upcallStub(MethodHandle target, FunctionDescriptor function, Arena arena, Option... options);

    SymbolLookup defaultLookup();

    Map<String, MemoryLayout> canonicalLayouts();

    /** How a call differs from a plain one. There are none yet, so no program can make one. */
    interface Option {
    }
}
