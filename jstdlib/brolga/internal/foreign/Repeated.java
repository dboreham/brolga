package brolga.internal.foreign;

import java.lang.foreign.MemoryLayout;
import java.lang.foreign.SequenceLayout;
import java.util.Objects;

/** An element layout, a number of times over. */
public final class Repeated extends Shape implements SequenceLayout {
    final long count;
    final Shape element;

    private Repeated(long count, Shape element, long alignment, String name) {
        super(count * element.size, alignment, name);
        this.count = count;
        this.element = element;
    }

    public static SequenceLayout of(long count, MemoryLayout element) {
        if (count < 0) {
            throw new IllegalArgumentException("The provided elementCount is negative: " + count);
        }
        Shape shape = (Shape) Objects.requireNonNull(element);
        if (shape.size % shape.alignment != 0) {
            throw new IllegalArgumentException("Element layout size is not multiple of alignment");
        }
        checkTotal(count, shape);
        return new Repeated(count, shape, shape.alignment, null);
    }

    private static void checkTotal(long count, Shape element) {
        if (element.size != 0
                && (count > Long.MAX_VALUE / element.size || count < Long.MIN_VALUE / element.size)) {
            throw new IllegalArgumentException("Layout size exceeds Long.MAX_VALUE");
        }
    }

    @Override
    Shape with(String name, long alignment) {
        return new Repeated(count, element, alignment, name);
    }

    @Override
    long naturalAlignment() {
        return element.alignment;
    }

    @Override
    String body() {
        // A JVM writes a star for the largest count that elements of this size allow. Elements
        // without bytes allow any count a long holds.
        boolean largest = count == Long.MAX_VALUE / Math.max(element.size, 1);
        return "[" + (largest ? "*" : String.valueOf(count)) + ":" + element + "]";
    }

    @Override
    boolean sameContents(Shape other) {
        Repeated repeated = (Repeated) other;
        return repeated.count == count && repeated.element.equals(element);
    }

    @Override
    public MemoryLayout elementLayout() {
        return element;
    }

    @Override
    public long elementCount() {
        return count;
    }

    @Override
    public SequenceLayout withElementCount(long elementCount) {
        checkTotal(elementCount, element);
        if (elementCount < 0) {
            throw new IllegalArgumentException("Invalid byte size: " + elementCount * element.size);
        }
        return new Repeated(elementCount, element, alignment, nameOrNull());
    }

    @Override
    public SequenceLayout flatten() {
        // Elements without bytes can be repeated more often than a long counts. A negative total
        // stands for that, until a count of 0 further in empties the sequence.
        long total = count;
        Shape inner = element;
        while (inner instanceof Repeated repeated) {
            if (repeated.count == 0) {
                total = 0;
            } else if (total < 0 || total > Long.MAX_VALUE / repeated.count) {
                total = -1;
            } else {
                total *= repeated.count;
            }
            inner = repeated.element;
        }
        if (total < 0) {
            throw new IllegalArgumentException("Element count exceeds Long.MAX_VALUE");
        }
        return new Repeated(total, inner, inner.alignment, null);
    }

    // The documentation of reshape does not mention the array it is given. A JVM leaves the
    // inferred count in it, also when the counts then turn out not to match, so a program can read
    // it there. tests/probes/ReshapeProbe.java shows that, and which fault a JVM reports when a
    // call has several.
    @Override
    public SequenceLayout reshape(long... elementCounts) {
        Objects.requireNonNull(elementCounts);
        if (elementCounts.length == 0) {
            throw new IllegalArgumentException();
        }
        SequenceLayout flat = flatten();
        // Each given count divides what is left of the total. That forms no product, which could
        // overflow, and what remains at the end is the count that -1 stands for.
        long total = flat.elementCount();
        long left = total;
        boolean exact = true;
        int inferred = -1;
        for (int i = 0; i < elementCounts.length; i++) {
            long count = elementCounts[i];
            if (count == -1) {
                if (inferred >= 0) {
                    throw new IllegalArgumentException("Too many unspecified element counts");
                }
                inferred = i;
            } else if (count <= 0) {
                throw new IllegalArgumentException("Invalid element count: " + count);
            } else {
                exact &= left % count == 0;
                left /= count;
            }
        }
        if (inferred >= 0) {
            elementCounts[inferred] = left;
        }
        if (!exact || (inferred < 0 && left != 1)) {
            throw new IllegalArgumentException(
                    "Element counts do not match expected size: " + total);
        }
        MemoryLayout nested = flat.elementLayout();
        for (int i = elementCounts.length - 1; i >= 0; i--) {
            nested = of(elementCounts[i], nested);
        }
        return (SequenceLayout) nested;
    }

    @Override
    public Repeated withName(String name) {
        return (Repeated) super.withName(name);
    }

    @Override
    public Repeated withoutName() {
        return (Repeated) super.withoutName();
    }

    @Override
    public Repeated withByteAlignment(long byteAlignment) {
        if (!isPowerOfTwo(byteAlignment) || byteAlignment < element.alignment) {
            throw new IllegalArgumentException("Invalid alignment constraint");
        }
        return (Repeated) with(nameOrNull(), byteAlignment);
    }
}
