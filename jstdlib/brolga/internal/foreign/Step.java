package brolga.internal.foreign;

import java.lang.foreign.MemoryLayout;
import java.lang.foreign.StructLayout;
import java.util.Objects;

/** One element of a layout path. */
public final class Step implements MemoryLayout.PathElement {
    private static final int NAMED_MEMBER = 0;
    private static final int NUMBERED_MEMBER = 1;
    private static final int ELEMENT = 2;
    private static final int ANY_ELEMENT = 3;
    private static final int ELEMENTS = 4;
    private static final int DEREFERENCE = 5;

    private final int kind;
    private final String name;
    /** The member or element index, or the first of a range. */
    private final long index;
    private final long stride;

    private Step(int kind, String name, long index, long stride) {
        this.kind = kind;
        this.name = name;
        this.index = index;
        this.stride = stride;
    }

    public static Step member(String name) {
        return new Step(NAMED_MEMBER, Objects.requireNonNull(name), 0, 0);
    }

    public static Step member(long index) {
        return new Step(NUMBERED_MEMBER, null, checkIndex(index), 0);
    }

    public static Step element(long index) {
        return new Step(ELEMENT, null, checkIndex(index), 0);
    }

    public static Step anyElement() {
        return new Step(ANY_ELEMENT, null, 0, 0);
    }

    public static Step elements(long start, long stride) {
        if (start < 0) {
            throw new IllegalArgumentException("Start index must be positive: " + start);
        }
        if (stride == 0) {
            throw new IllegalArgumentException("Step must be != 0: " + stride);
        }
        return new Step(ELEMENTS, null, start, stride);
    }

    public static Step dereference() {
        return new Step(DEREFERENCE, null, 0, 0);
    }

    private static long checkIndex(long index) {
        if (index < 0) {
            throw new IllegalArgumentException("Index < 0");
        }
        return index;
    }

    /**
     * Returns the layout that {@code path} leads to from {@code root}. With {@code wantsOffset}
     * the path must say which element of each sequence, and its offset is left in
     * {@code offset[0]}; without it the path may not say.
     */
    static Shape follow(Shape root, MemoryLayout.PathElement[] path, boolean wantsOffset, long[] offset) {
        Shape[] passed = new Shape[path.length + 1];
        passed[0] = root;
        for (int i = 0; i < path.length; i++) {
            Step step = (Step) path[i];
            boolean isMember = step.kind == NAMED_MEMBER || step.kind == NUMBERED_MEMBER;
            if (!isMember && step.kind != (wantsOffset ? ELEMENT : ANY_ELEMENT)) {
                throw new IllegalArgumentException("Invalid selection in layout path: " + step);
            }
            if (isMember) {
                if (!(passed[i] instanceof Group group)) {
                    throw bad("attempting to select a group element from a non-group layout: ", passed, i);
                }
                passed[i + 1] = step.memberOf(group, passed, i, offset);
            } else {
                if (!(passed[i] instanceof Repeated repeated)) {
                    throw bad("attempting to select a sequence element from a non-sequence layout: ", passed, i);
                }
                if (wantsOffset) {
                    if (step.index >= repeated.count) {
                        throw bad("sequence index out of bounds; index: " + step.index + ", elementCount is "
                                + repeated.count + " for layout ", passed, i);
                    }
                    offset[0] += step.index * repeated.element.size;
                }
                passed[i + 1] = repeated.element;
            }
        }
        return passed[path.length];
    }

    private Shape memberOf(Group group, Shape[] passed, int depth, long[] offset) {
        long before = 0;
        long number = 0;
        for (MemoryLayout member : group.members) {
            Shape shape = (Shape) member;
            if (kind == NAMED_MEMBER ? name.equals(shape.nameOrNull()) : number == index) {
                if (group instanceof StructLayout) {
                    offset[0] += before;
                }
                return shape;
            }
            before += shape.size;
            number++;
        }
        String wanted = kind == NAMED_MEMBER ? "cannot resolve '" + name + "' in layout "
                : "cannot resolve element " + index + " in layout: ";
        throw bad(wanted, passed, depth);
    }

    /** A failure at the layout {@code passed[depth]}, which also names the layouts around it. */
    private static IllegalArgumentException bad(String what, Shape[] passed, int depth) {
        StringBuilder message = new StringBuilder("Bad layout path: ").append(what).append(passed[depth]);
        for (int i = depth - 1; i >= 0; i--) {
            message.append(", selected from: ").append(passed[i]);
        }
        return new IllegalArgumentException(message.toString());
    }

    @Override
    public boolean equals(Object other) {
        return other instanceof Step step && step.kind == kind && step.index == index && step.stride == stride
                && Objects.equals(step.name, name);
    }

    @Override
    public int hashCode() {
        return Objects.hash(kind, name, index, stride);
    }

    @Override
    public String toString() {
        return switch (kind) {
            case NAMED_MEMBER -> "groupElement(\"" + name + "\")";
            case NUMBERED_MEMBER -> "groupElement(" + index + ")";
            case ELEMENT -> "sequenceElement(" + index + ")";
            case ANY_ELEMENT -> "sequenceElement()";
            case ELEMENTS -> "sequenceElement(" + index + ", " + stride + ")";
            default -> "dereferenceElement()";
        };
    }
}
