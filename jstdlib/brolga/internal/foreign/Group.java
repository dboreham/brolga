package brolga.internal.foreign;

import java.lang.foreign.MemoryLayout;
import java.lang.foreign.StructLayout;
import java.lang.foreign.UnionLayout;
import java.util.List;

/** Member layouts, one after the other in a struct and on top of each other in a union. */
public abstract class Group extends Shape {
    final List<MemoryLayout> members;
    /** The widest alignment of a member, or 1 with no members. */
    final long widest;

    private Group(long size, long alignment, String name, List<MemoryLayout> members, long widest) {
        super(size, alignment, name);
        this.members = members;
        this.widest = widest;
    }

    public static StructLayout struct(MemoryLayout... elements) {
        List<MemoryLayout> members = List.of(elements);
        long size = 0;
        long widest = 1;
        for (MemoryLayout member : members) {
            if (size % member.byteAlignment() != 0) {
                throw new IllegalArgumentException("Invalid alignment constraint for member layout: " + member);
            }
            if (member.byteSize() > Long.MAX_VALUE - size) {
                throw new IllegalArgumentException("Layout size exceeds Long.MAX_VALUE");
            }
            size += member.byteSize();
            widest = Math.max(widest, member.byteAlignment());
        }
        return new Struct(size, widest, null, members, widest);
    }

    public static UnionLayout union(MemoryLayout... elements) {
        List<MemoryLayout> members = List.of(elements);
        long size = 0;
        long widest = 1;
        for (MemoryLayout member : members) {
            size = Math.max(size, member.byteSize());
            widest = Math.max(widest, member.byteAlignment());
        }
        return new Union(size, widest, null, members, widest);
    }

    public List<MemoryLayout> memberLayouts() {
        return members;
    }

    @Override
    long naturalAlignment() {
        return widest;
    }

    @Override
    boolean sameContents(Shape other) {
        return ((Group) other).members.equals(members);
    }

    final String joined(String between) {
        StringBuilder text = new StringBuilder("[");
        for (int i = 0; i < members.size(); i++) {
            if (i > 0) {
                text.append(between);
            }
            text.append(members.get(i));
        }
        return text.append(']').toString();
    }

    final long checkedAlignment(long byteAlignment) {
        if (!isPowerOfTwo(byteAlignment) || byteAlignment < widest) {
            throw new IllegalArgumentException("Invalid alignment constraint");
        }
        return byteAlignment;
    }

    private static final class Struct extends Group implements StructLayout {
        Struct(long size, long alignment, String name, List<MemoryLayout> members, long widest) {
            super(size, alignment, name, members, widest);
        }

        @Override
        Shape with(String name, long alignment) {
            return new Struct(size, alignment, name, members, widest);
        }

        @Override
        String body() {
            return joined("");
        }

        @Override
        public Struct withName(String name) {
            return (Struct) super.withName(name);
        }

        @Override
        public Struct withoutName() {
            return (Struct) super.withoutName();
        }

        @Override
        public Struct withByteAlignment(long byteAlignment) {
            return (Struct) with(nameOrNull(), checkedAlignment(byteAlignment));
        }
    }

    private static final class Union extends Group implements UnionLayout {
        Union(long size, long alignment, String name, List<MemoryLayout> members, long widest) {
            super(size, alignment, name, members, widest);
        }

        @Override
        Shape with(String name, long alignment) {
            return new Union(size, alignment, name, members, widest);
        }

        @Override
        String body() {
            return joined("|");
        }

        @Override
        public Union withName(String name) {
            return (Union) super.withName(name);
        }

        @Override
        public Union withoutName() {
            return (Union) super.withoutName();
        }

        @Override
        public Union withByteAlignment(long byteAlignment) {
            return (Union) with(nameOrNull(), checkedAlignment(byteAlignment));
        }
    }
}
