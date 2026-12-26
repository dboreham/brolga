package java.lang.foreign;

import java.nio.ByteOrder;
import java.util.Optional;

/** The layout of an address, which may say what the address points at. */
public interface AddressLayout extends ValueLayout {
    Optional<MemoryLayout> targetLayout();

    AddressLayout withTargetLayout(MemoryLayout layout);

    AddressLayout withoutTargetLayout();

    @Override
    AddressLayout withName(String name);

    @Override
    AddressLayout withoutName();

    @Override
    AddressLayout withByteAlignment(long byteAlignment);

    @Override
    AddressLayout withOrder(ByteOrder order);
}
