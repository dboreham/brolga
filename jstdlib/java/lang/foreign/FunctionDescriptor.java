package java.lang.foreign;

import brolga.internal.foreign.Signature;
import java.lang.invoke.MethodType;
import java.util.List;
import java.util.Optional;

/** The layouts of a C function's result and arguments. */
public interface FunctionDescriptor {
    static FunctionDescriptor of(MemoryLayout resLayout, MemoryLayout... argLayouts) {
        return Signature.of(resLayout, argLayouts);
    }

    static FunctionDescriptor ofVoid(MemoryLayout... argLayouts) {
        return Signature.ofVoid(argLayouts);
    }

    Optional<MemoryLayout> returnLayout();

    List<MemoryLayout> argumentLayouts();

    FunctionDescriptor appendArgumentLayouts(MemoryLayout... addedLayouts);

    FunctionDescriptor insertArgumentLayouts(int index, MemoryLayout... addedLayouts);

    FunctionDescriptor changeReturnLayout(MemoryLayout newReturn);

    FunctionDescriptor dropReturnLayout();

    MethodType toMethodType();

    @Override
    boolean equals(Object other);

    @Override
    int hashCode();

    @Override
    String toString();
}
