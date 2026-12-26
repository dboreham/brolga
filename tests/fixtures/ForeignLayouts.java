import java.lang.foreign.*;
import java.nio.ByteOrder;
import static java.lang.foreign.ValueLayout.*;
import static java.lang.foreign.MemoryLayout.PathElement.*;
import java.nio.charset.Charset;
import java.nio.charset.CharsetDecoder;
import java.nio.charset.CharsetEncoder;
import java.nio.charset.StandardCharsets;

// Layouts and paths into them, strings, addresses and segment allocators.
public class ForeignLayouts {
    interface Action { Object run() throws Throwable; }

    static void t(String name, Action action) {
        try {
            System.out.println(name + " = " + mask(String.valueOf(action.run())));
        } catch (Throwable e) {
            System.out.println(name + " ! " + e.getClass().getName() + ": " + mask(String.valueOf(e.getMessage())));
            for (Throwable s : e.getSuppressed()) {
                System.out.println("    suppressed " + s.getClass().getName() + ": " + s.getMessage());
            }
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

    static void v(String name, Runnable r) {
        t(name, () -> { r.run(); return "ok"; });
    }

    static void other(Runnable r) {
        Thread th = new Thread(r);
        th.start();
        try { th.join(); } catch (InterruptedException e) { throw new AssertionError(e); }
    }

    /** A charset that is none of the standard ones. */
    static final class Own extends Charset {
        Own() {
            super("x-own", null);
        }

        @Override
        public boolean contains(Charset other) {
            return false;
        }

        @Override
        public CharsetDecoder newDecoder() {
            return StandardCharsets.UTF_8.newDecoder();
        }

        @Override
        public CharsetEncoder newEncoder() {
            return StandardCharsets.UTF_8.newEncoder();
        }
    }

    public static void main(String[] args) throws Throwable {
        strings();
        text();
        addresses();
        layouts();
        more();
        paths();
        allocators();
        addressFrom();
    }

    static void strings() {
        Arena a = Arena.ofConfined();
        MemorySegment s = a.allocate(16, 16);
        v("set hello", () -> s.setString(0, "hello"));
        t("get", () -> s.getString(0));
        t("get 2", () -> s.getString(2));
        t("get 6", () -> s.getString(6));
        t("get 16", () -> s.getString(16));
        t("get 17", () -> s.getString(17));
        t("get -1", () -> s.getString(-1));
        t("get max", () -> s.getString(Long.MAX_VALUE));
        v("set 15 chars", () -> s.setString(0, "123456789012345"));
        t("get", () -> s.getString(0));
        v("set 16 chars", () -> s.setString(0, "abcdefghijklmnop"));
        t("unchanged", () -> s.getString(0));
        v("set at 13", () -> s.setString(13, "ab"));
        v("set at 14", () -> s.setString(14, "ab"));
        v("set at -1", () -> s.setString(-1, "ab"));
        v("set at 17", () -> s.setString(17, ""));
        v("set at max", () -> s.setString(Long.MAX_VALUE, ""));
        v("set null", () -> s.setString(0, null));
        v("set ro", () -> s.asReadOnly().setString(0, "x"));
        v("set ro long", () -> s.asReadOnly().setString(0, "abcdefghijklmnop"));
        for (int i = 0; i < 16; i++) s.set(JAVA_BYTE, i, (byte) 'x');
        t("unterminated", () -> s.getString(0));
        t("unterminated 16", () -> s.getString(16));
        Charset[] sets = {StandardCharsets.US_ASCII, StandardCharsets.ISO_8859_1, StandardCharsets.UTF_8,
            StandardCharsets.UTF_16, StandardCharsets.UTF_16BE, StandardCharsets.UTF_16LE,
            Charset.forName("UTF-32"), Charset.forName("UTF-32BE"), Charset.forName("UTF-32LE")};
        for (Charset cs : sets) {
            var w = a.allocate(64, 4);
            for (int i = 0; i < 64; i++) w.set(JAVA_BYTE, i, (byte) -1);
            v(cs + " set", () -> w.setString(0, "h\u00e9\u20ac\ud83d\ude00", cs));
            t(cs + " bytes", () -> { var b = new StringBuilder(); for (int i = 0; i < 28; i++) b.append(w.get(JAVA_BYTE, i)).append(' '); return b.toString(); });
            t(cs + " get", () -> w.getString(0, cs));
            var u = a.allocate(16, 4);
            for (int i = 0; i < 16; i++) u.set(JAVA_BYTE, i, (byte) 1);
            t(cs + " unterminated", () -> u.getString(0, cs));
            var z = a.allocate(8, 4);
            z.set(JAVA_BYTE, 1, (byte) 65);
            // A JVM reads past the end here in UTF-32, and what it finds there differs by run.
            if (!cs.name().startsWith("UTF-32")) {
                t(cs + " odd", () -> z.getString(1, cs));
            }
            t(cs + " allocateFrom", () -> a.allocateFrom("ab", cs).byteSize());
        }
        t("other charset get", () -> s.getString(0, new Own()));
        v("other charset set", () -> s.setString(0, "a", new Own()));
        t("other charset alloc", () -> a.allocateFrom("a", new Own()));
        v("set nul inside", () -> s.setString(0, "a\0b"));
        t("get nul inside", () -> s.getString(0) + "|" + s.getString(2));
        t("allocateFrom", () -> a.allocateFrom("h\u00e9").byteSize());
        t("allocateFrom null", () -> a.allocateFrom((String) null));
        v("bad utf8", () -> { s.set(JAVA_BYTE, 0, (byte) -61); s.set(JAVA_BYTE, 1, (byte) 0); });
        t("bad utf8 get", () -> s.getString(0).length() + " " + (int) s.getString(0).charAt(0));
        a.close();
    }

    static void addresses() {
        Arena a = Arena.ofConfined();
        MemorySegment s = a.allocate(32, 16);
        MemorySegment target = a.allocate(16, 16);
        target.set(JAVA_INT, 4, 99);
        s.set(ADDRESS, 0, target);
        MemorySegment p = s.get(ADDRESS, 0);
        t("p size", () -> p.byteSize());
        t("p eq", () -> p.equals(target));
        t("p global", () -> p.scope().equals(Arena.global().scope()));
        t("p ro", () -> p.isReadOnly());
        t("p get", () -> p.get(JAVA_INT, 0));
        t("p from ro", () -> s.asReadOnly().get(ADDRESS, 0).isReadOnly());
        t("p reinterpret", () -> p.reinterpret(16).get(JAVA_INT, 4));
        AddressLayout ints = ADDRESS.withTargetLayout(MemoryLayout.sequenceLayout(4, JAVA_INT));
        t("target size", () -> s.get(ints, 0).byteSize());
        t("target get", () -> s.get(ints, 0).get(JAVA_INT, 4));
        t("target global", () -> s.get(ints, 0).scope().equals(Arena.global().scope()));
        AddressLayout big = ADDRESS.withTargetLayout(MemoryLayout.sequenceLayout(4, JAVA_INT).withByteAlignment(64));
        s.set(JAVA_LONG, 8, 12345);
        t("target misaligned", () -> s.get(big, 8));
        AddressLayout mis = ADDRESS.withTargetLayout(JAVA_LONG);
        s.set(JAVA_LONG, 16, 3);
        t("target misaligned long", () -> s.get(mis, 16));
        s.set(JAVA_LONG, 16, 0);
        t("target null", () -> s.get(mis, 16).byteSize());
        t("idx addr", () -> s.getAtIndex(ADDRESS, 0).equals(target));
        v("set idx addr", () -> s.setAtIndex(ADDRESS, 3, p));
        v("set NULL", () -> s.set(ADDRESS, 24, MemorySegment.NULL));
        t("got NULL", () -> s.get(ADDRESS, 24).equals(MemorySegment.NULL));
        v("set null ref", () -> s.set(ADDRESS, 24, null));
        v("set null ref closed-offset", () -> s.set(ADDRESS, 100, null));
        Arena b = Arena.ofConfined();
        MemorySegment dead = b.allocate(8);
        b.close();
        v("set closed value", () -> s.set(ADDRESS, 24, dead));
        v("set closed value oob", () -> s.set(ADDRESS, 100, dead));
        other(() -> v("thread set value", () -> {
            try (Arena shared = Arena.ofShared()) {
                shared.allocate(8).set(ADDRESS, 0, target);
            }
        }));
        t("big endian addr", () -> Long.toHexString(s.get(ADDRESS.withOrder(ByteOrder.BIG_ENDIAN), 0).address() ^ Long.reverseBytes(target.address())));
        a.close();
    }

    static void layouts() {
        MemoryLayout[] all = {
            JAVA_BYTE, JAVA_BOOLEAN, JAVA_CHAR, JAVA_SHORT, JAVA_INT, JAVA_LONG, JAVA_FLOAT, JAVA_DOUBLE, ADDRESS,
            JAVA_INT_UNALIGNED, ADDRESS_UNALIGNED, JAVA_INT.withOrder(ByteOrder.BIG_ENDIAN), JAVA_INT.withName("x"),
            JAVA_INT.withByteAlignment(8).withName("y"), ADDRESS.withTargetLayout(JAVA_INT), ADDRESS.withName("p").withTargetLayout(JAVA_INT.withName("q")),
            MemoryLayout.paddingLayout(3), MemoryLayout.paddingLayout(3).withName("pad"), MemoryLayout.paddingLayout(4).withByteAlignment(2),
            MemoryLayout.sequenceLayout(3, JAVA_INT), MemoryLayout.sequenceLayout(0, JAVA_INT).withName("s"),
            MemoryLayout.sequenceLayout(2, JAVA_INT).withByteAlignment(8),
            MemoryLayout.structLayout(), MemoryLayout.structLayout(JAVA_INT, JAVA_INT.withName("b")).withName("S"),
            MemoryLayout.structLayout(JAVA_LONG).withByteAlignment(16),
            MemoryLayout.unionLayout(), MemoryLayout.unionLayout(JAVA_INT, JAVA_LONG).withName("U"),
        };
        for (MemoryLayout l : all) {
            t("layout", () -> l + " size " + l.byteSize() + " align " + l.byteAlignment() + " name " + l.name());
        }
        t("eq", () -> JAVA_INT.equals(JAVA_INT.withName("a").withoutName()));
        t("eq name", () -> JAVA_INT.equals(JAVA_INT.withName("a")));
        t("eq order", () -> JAVA_INT.equals(JAVA_INT.withOrder(ByteOrder.BIG_ENDIAN)));
        t("eq align", () -> JAVA_INT.equals(JAVA_INT.withByteAlignment(1)));
        t("eq unaligned", () -> JAVA_INT_UNALIGNED.equals(JAVA_INT.withByteAlignment(1)));
        t("eq float", () -> JAVA_INT.equals((Object) JAVA_FLOAT));
        t("eq addr target", () -> ADDRESS.equals(ADDRESS.withTargetLayout(JAVA_INT)));
        t("eq struct", () -> MemoryLayout.structLayout(JAVA_INT).equals(MemoryLayout.structLayout(JAVA_INT)));
        t("eq struct union", () -> MemoryLayout.structLayout(JAVA_INT).equals(MemoryLayout.unionLayout(JAVA_INT)));
        t("eq seq", () -> MemoryLayout.sequenceLayout(2, JAVA_INT).equals(MemoryLayout.sequenceLayout(2, JAVA_INT)));
        t("eq padding", () -> MemoryLayout.paddingLayout(2).equals(MemoryLayout.paddingLayout(2)));
        t("hash eq", () -> MemoryLayout.structLayout(JAVA_INT).hashCode() == MemoryLayout.structLayout(JAVA_INT).hashCode());
        t("hash name", () -> JAVA_INT.hashCode() == JAVA_INT.withName("a").hashCode());
        t("eq null", () -> JAVA_INT.equals(null));
        t("order", () -> JAVA_INT.order() + " " + JAVA_INT.withOrder(ByteOrder.BIG_ENDIAN).order());
        t("carriers", () -> "" + JAVA_BYTE.carrier() + JAVA_BOOLEAN.carrier() + JAVA_CHAR.carrier() + JAVA_SHORT.carrier() + JAVA_INT.carrier() + JAVA_LONG.carrier() + JAVA_FLOAT.carrier() + JAVA_DOUBLE.carrier() + ADDRESS.carrier());
        t("target", () -> ADDRESS.targetLayout() + " " + ADDRESS.withTargetLayout(JAVA_INT).targetLayout() + " " + ADDRESS.withTargetLayout(JAVA_INT).withoutTargetLayout().targetLayout());
        t("target name kept", () -> ADDRESS.withTargetLayout(JAVA_INT).withName("n").withOrder(ByteOrder.BIG_ENDIAN).withByteAlignment(4));
        t("align 3", () -> JAVA_INT.withByteAlignment(3));
        t("align 0", () -> JAVA_INT.withByteAlignment(0));
        t("align -2", () -> JAVA_INT.withByteAlignment(-2));
        t("align min", () -> JAVA_INT.withByteAlignment(Long.MIN_VALUE));
        t("align 1<<62", () -> JAVA_INT.withByteAlignment(1L << 62).byteAlignment());
        t("seq align lower", () -> MemoryLayout.sequenceLayout(2, JAVA_INT).withByteAlignment(2));
        t("struct align lower", () -> MemoryLayout.structLayout(JAVA_INT).withByteAlignment(2));
        t("union align lower", () -> MemoryLayout.unionLayout(JAVA_LONG).withByteAlignment(4));
        t("padding 0", () -> MemoryLayout.paddingLayout(0));
        t("padding -1", () -> MemoryLayout.paddingLayout(-1));
        t("seq -1", () -> MemoryLayout.sequenceLayout(-1, JAVA_INT));
        t("seq overflow", () -> MemoryLayout.sequenceLayout(Long.MAX_VALUE, JAVA_INT));
        t("seq max byte", () -> MemoryLayout.sequenceLayout(Long.MAX_VALUE, JAVA_BYTE).byteSize());
        t("seq bad elem", () -> MemoryLayout.sequenceLayout(2, JAVA_INT.withByteAlignment(8)));
        t("seq zero-count bad elem", () -> MemoryLayout.sequenceLayout(0, JAVA_INT.withByteAlignment(8)));
        t("struct bad", () -> MemoryLayout.structLayout(JAVA_BYTE, JAVA_INT));
        t("struct bad named", () -> MemoryLayout.structLayout(JAVA_SHORT, JAVA_LONG.withName("x")));
        t("union unaligned member", () -> MemoryLayout.unionLayout(JAVA_BYTE, JAVA_INT).byteAlignment());
        t("struct overflow", () -> MemoryLayout.structLayout(MemoryLayout.sequenceLayout(Long.MAX_VALUE, JAVA_BYTE), JAVA_BYTE));
        t("struct null", () -> MemoryLayout.structLayout(JAVA_BYTE, null));
        t("name null", () -> JAVA_INT.withName(null));
        t("seq null", () -> MemoryLayout.sequenceLayout(1, null));
        SequenceLayout seq = MemoryLayout.sequenceLayout(12, JAVA_INT);
        t("seq element", () -> seq.elementLayout() + " " + seq.elementCount());
        t("withElementCount", () -> seq.withElementCount(3));
        t("withElementCount -1", () -> seq.withElementCount(-1));
        t("reshape 3,4", () -> seq.reshape(3, 4));
        t("reshape -1,4", () -> seq.reshape(-1, 4));
        t("reshape 2,-1,2", () -> seq.reshape(2, -1, 2));
        t("reshape 5", () -> seq.reshape(5));
        t("reshape 5,-1", () -> seq.reshape(5, -1));
        t("reshape -1,-1", () -> seq.reshape(-1, -1));
        t("reshape 0", () -> seq.reshape(0, -1));
        t("reshape -2", () -> seq.reshape(-2));
        t("reshape none", () -> seq.reshape());
        t("flatten", () -> seq.reshape(3, 4).flatten());
        t("flatten nested", () -> MemoryLayout.sequenceLayout(2, MemoryLayout.sequenceLayout(3, MemoryLayout.sequenceLayout(4, JAVA_BYTE))).flatten());
        t("named reshape", () -> seq.withName("n").reshape(3, 4));
        t("named flatten", () -> seq.reshape(3, 4).withName("n").flatten());
        t("members", () -> MemoryLayout.structLayout(JAVA_INT, JAVA_FLOAT).memberLayouts());
        v("members immutable", () -> MemoryLayout.structLayout(JAVA_INT).memberLayouts().add(JAVA_INT));
    }


    static void more() {
        SequenceLayout seq = MemoryLayout.sequenceLayout(12, JAVA_INT);
        t("struct align 3", () -> MemoryLayout.structLayout(JAVA_INT).withByteAlignment(3));
        t("seq align 3", () -> seq.withByteAlignment(3));
        t("padding align 3", () -> MemoryLayout.paddingLayout(3).withByteAlignment(3));
        t("padding named", () -> MemoryLayout.paddingLayout(4).withByteAlignment(2).withName("p"));
        t("seq -1 null", () -> MemoryLayout.sequenceLayout(-1, null));
        t("seq overflow and bad", () -> MemoryLayout.sequenceLayout(Long.MAX_VALUE, JAVA_INT.withByteAlignment(8)));
        t("struct bad then null", () -> MemoryLayout.structLayout(JAVA_BYTE, JAVA_INT, null));
        t("union null", () -> MemoryLayout.unionLayout(JAVA_BYTE, null));
        t("reshape bad then many", () -> seq.reshape(-1, 0, -1));
        t("reshape many then bad", () -> seq.reshape(-1, -1, 0));
        t("reshape mismatch then bad", () -> seq.reshape(5, 0));
        t("reshape empty", () -> MemoryLayout.sequenceLayout(0, JAVA_INT).reshape(2, -1));
        t("reshape nested", () -> MemoryLayout.sequenceLayout(2, MemoryLayout.sequenceLayout(6, JAVA_INT)).reshape(3, 4));
        t("reshape drops", () -> seq.withName("n").withByteAlignment(8).reshape(3, 4));
        t("count keeps", () -> seq.withName("n").withByteAlignment(8).withElementCount(3));
        t("count -1 bytes", () -> MemoryLayout.sequenceLayout(4, JAVA_BYTE).withElementCount(-1));
        t("count min", () -> seq.withElementCount(Long.MIN_VALUE));
        t("count max", () -> seq.withElementCount(Long.MAX_VALUE));
        reshapes();
        stars();
        t("renamed", () -> JAVA_INT.withName("a").withName("b").withOrder(ByteOrder.BIG_ENDIAN).withByteAlignment(1));
        t("empty name", () -> JAVA_INT.withName(""));
        t("kinds", () -> {
            StringBuilder out = new StringBuilder();
            MemoryLayout[] all = {JAVA_BOOLEAN, JAVA_BYTE, JAVA_CHAR, JAVA_SHORT, JAVA_INT, JAVA_LONG, JAVA_FLOAT, JAVA_DOUBLE,
                ADDRESS, seq, MemoryLayout.structLayout(), MemoryLayout.unionLayout(), MemoryLayout.paddingLayout(1)};
            for (MemoryLayout each : all) {
                MemoryLayout l = each.withName("n").withoutName().withByteAlignment(each.byteAlignment());
                out.append(l.equals(each) && l.hashCode() == each.hashCode() && l.getClass() == each.getClass());
                out.append(l instanceof OfBoolean ? "z" : l instanceof OfByte ? "b" : l instanceof OfChar ? "c"
                        : l instanceof OfShort ? "s" : l instanceof OfInt ? "i" : l instanceof OfLong ? "j"
                        : l instanceof OfFloat ? "f" : l instanceof OfDouble ? "d" : l instanceof AddressLayout ? "a"
                        : l instanceof SequenceLayout ? "Q" : l instanceof StructLayout ? "S"
                        : l instanceof UnionLayout ? "U" : l instanceof PaddingLayout ? "P" : "?");
                out.append(l instanceof GroupLayout ? "g " : l instanceof ValueLayout ? "v " : " ");
            }
            return out.toString();
        });
        var deep = MemoryLayout.structLayout(
                MemoryLayout.structLayout(MemoryLayout.sequenceLayout(2, JAVA_INT).withName("q")).withName("m")).withName("R");
        t("deep group", () -> deep.byteOffset(groupElement("m"), groupElement("q"), groupElement("z")));
        t("deep index", () -> deep.byteOffset(groupElement("m"), groupElement("q"), sequenceElement(5)));
        t("deep name", () -> deep.byteOffset(groupElement("m"), groupElement("z")));
        t("bad then open", () -> deep.byteOffset(groupElement("nope"), sequenceElement()));
        t("open then bad", () -> deep.byteOffset(groupElement("m"), dereferenceElement(), groupElement("zz")));
        t("null later", () -> deep.byteOffset(groupElement("nope"), null));
        t("big offset", () -> MemoryLayout.sequenceLayout(Long.MAX_VALUE, JAVA_BYTE).byteOffset(sequenceElement(Long.MAX_VALUE - 1)));
        t("elements", () -> "" + groupElement("a") + groupElement(2) + sequenceElement() + sequenceElement(7)
                + sequenceElement(3, -1) + dereferenceElement() + sequenceElement(1, 2).equals(sequenceElement(1, 2))
                + groupElement(1).equals(groupElement(2)));
        t("range -1 0", () -> sequenceElement(-1, 0));
        // Offsets known only at run time, from names read at run time.
        String[] names = {"x", "y"};
        for (String name : names) {
            t("offset of " + name, () -> MemoryLayout.structLayout(JAVA_INT.withName("x"), JAVA_LONG_UNALIGNED.withName("y"))
                    .byteOffset(groupElement(name)));
        }
    }

    static void reshapes() {
        SequenceLayout seq = MemoryLayout.sequenceLayout(12, JAVA_INT);
        SequenceLayout none = MemoryLayout.sequenceLayout(0, JAVA_INT);
        SequenceLayout noBytes = MemoryLayout.sequenceLayout(0, JAVA_BYTE);
        // The inferred count is 0, and the layout inside it is too large to exist.
        reshape("empty inner too large", none, -1, Long.MAX_VALUE);
        reshape("empty inner just too large", none, -1, Long.MAX_VALUE / 4 + 1);
        reshape("empty inner largest", none, -1, Long.MAX_VALUE / 4);
        reshape("empty inner too large twice", none, -1, 1L << 31, 1L << 31);
        // The inferred count is 0, and the given ones overflow as a product.
        reshape("empty huge product", noBytes, Long.MAX_VALUE, 2, -1);
        reshape("empty huge square", noBytes, Long.MAX_VALUE, Long.MAX_VALUE, -1);
        reshape("empty huge after", noBytes, 2, -1, Long.MAX_VALUE);
        reshape("empty huge before and after", noBytes, -1, Long.MAX_VALUE, 2);
        reshape("empty given only", noBytes, Long.MAX_VALUE, Long.MAX_VALUE);
        reshape("empty no inferred", none, 5);
        reshape("empty alone", none, -1);
        // The caller's array after a call.
        reshape("too large a count", seq, -1, 24);
        reshape("does not divide", seq, 2, -1, 5);
        reshape("divides before a remainder", seq, 5, -1, 6);
        reshape("no such count", seq, -1, 0);
        reshape("no counts", MemoryLayout.sequenceLayout(1, JAVA_INT));
        reshape("many ones", seq, 1, 1, 12, 1);
        reshape("inferred first", seq, -1, 4);
        reshape("inferred between", seq, 2, -1, 3);
        reshape("inferred alone", seq, -1);
        reshape("rounds down", seq, -1, 5);
        reshape("rounds to none", seq, -1, 13);
        reshape("none left over", seq, 5, 7, -1);
        reshape("empty between", none, 3, -1, 5);
        reshape("empty before two", none, -1, 2);
        reshape("empty against one", none, 1);
        // A count that is refused leaves the array alone, and the first from the left is named.
        reshape("bad after the open one", seq, -1, 4, -2);
        reshape("two open", seq, -1, -1);
        reshape("bad before two open", seq, -2, -1, -1);
        reshape("two open before bad", seq, -1, -1, -2);
        reshape("two bad", seq, 5, -3, 0);
        reshape("least count", seq, Long.MIN_VALUE);
        // The product of the counts passes a long. A JVM refuses these too, not always with the
        // same fault, so only the refusal is compared.
        refused("product past long", seq, 1L << 32, 1L << 32);
        refused("product past long, one open", seq, -1, 1L << 32, 1L << 32);
        refused("product wraps to the total", MemoryLayout.sequenceLayout(4, JAVA_INT), (1L << 62) + 1, 4);
        refused("inferred from a wrapped product", seq, -1, Long.MAX_VALUE, 2);
        // Elements without bytes: the count of the flattened layout can pass a long.
        SequenceLayout most = MemoryLayout.sequenceLayout(Long.MAX_VALUE, MemoryLayout.structLayout());
        reshape("no bytes all", most, -1);
        SequenceLayout signBit = MemoryLayout.sequenceLayout(2,
                MemoryLayout.sequenceLayout(1L << 62, MemoryLayout.structLayout()));
        // Only the class of the fault: a JVM's message here names a count that wrapped.
        t("flatten past long", () -> {
            try {
                return sized(signBit.flatten());
            } catch (IllegalArgumentException e) {
                return "refused";
            }
        });
        t("reshape past long", () -> {
            try {
                return sized(signBit.reshape(-1));
            } catch (IllegalArgumentException e) {
                return "refused";
            }
        });
        t("reshape no counts past long", () -> signBit.reshape());
        t("reshape null past long", () -> signBit.reshape((long[]) null));
        long[] open = {-1, -1};
        refused("past long before bad counts", signBit, open);
        t("past long before bad counts array", () -> java.util.Arrays.toString(open));
        t("flatten emptied", () -> sized(MemoryLayout.sequenceLayout(Long.MAX_VALUE,
                MemoryLayout.sequenceLayout(Long.MAX_VALUE, noBytes)).flatten()));
        t("flatten emptied first", () -> sized(MemoryLayout.sequenceLayout(0,
                MemoryLayout.sequenceLayout(Long.MAX_VALUE, most)).flatten()));
        t("flatten exactly long", () -> sized(MemoryLayout.sequenceLayout(7,
                MemoryLayout.sequenceLayout(Long.MAX_VALUE / 7, MemoryLayout.structLayout())).flatten()));
        t("reshape null", () -> seq.reshape((long[]) null));
    }

    /** The result or the fault, and then what the call left in the array. */
    static void reshape(String name, SequenceLayout layout, long... counts) {
        t(name, () -> sized(layout.reshape(counts)));
        t(name + " array", () -> java.util.Arrays.toString(counts));
    }

    static void refused(String name, SequenceLayout layout, long... counts) {
        t(name, () -> {
            try {
                return sized(layout.reshape(counts));
            } catch (IllegalArgumentException | ArithmeticException e) {
                return "refused";
            }
        });
    }

    /** The layout's text, and the size that the text does not say. */
    static String sized(SequenceLayout layout) {
        return layout + " in " + layout.byteSize();
    }

    /** A count prints as a star when it is the largest that the element allows. */
    static void stars() {
        MemoryLayout[] elements = {
            MemoryLayout.structLayout(), MemoryLayout.unionLayout(), MemoryLayout.sequenceLayout(0, JAVA_INT),
            MemoryLayout.sequenceLayout(Long.MAX_VALUE, MemoryLayout.structLayout()),
            JAVA_BYTE, JAVA_SHORT, MemoryLayout.paddingLayout(3), JAVA_INT, JAVA_LONG, ADDRESS,
            MemoryLayout.structLayout(JAVA_INT, JAVA_INT, JAVA_INT), MemoryLayout.sequenceLayout(3, JAVA_INT),
            MemoryLayout.paddingLayout(Long.MAX_VALUE / 2), MemoryLayout.paddingLayout(Long.MAX_VALUE / 2 + 1),
            MemoryLayout.paddingLayout(Long.MAX_VALUE), MemoryLayout.sequenceLayout(Long.MAX_VALUE / 4, JAVA_INT),
        };
        for (MemoryLayout element : elements) {
            long size = element.byteSize();
            long largest = size == 0 ? Long.MAX_VALUE : Long.MAX_VALUE / size;
            t("largest count", () -> sized(MemoryLayout.sequenceLayout(largest, element)));
            t("one below", () -> sized(MemoryLayout.sequenceLayout(largest - 1, element)));
            t("no elements", () -> sized(MemoryLayout.sequenceLayout(0, element)));
        }
        SequenceLayout ints = MemoryLayout.sequenceLayout(Long.MAX_VALUE / 4, JAVA_INT);
        t("star inside", () -> MemoryLayout.sequenceLayout(1, MemoryLayout.sequenceLayout(Long.MAX_VALUE / 8, JAVA_LONG)));
        t("star outside", () -> MemoryLayout.sequenceLayout(Long.MAX_VALUE / 8, MemoryLayout.sequenceLayout(2, JAVA_INT)));
        t("star named", () -> ints.withName("n").withByteAlignment(8));
        t("star packed", () -> MemoryLayout.sequenceLayout(Long.MAX_VALUE / 4, JAVA_INT_UNALIGNED));
        t("star member", () -> MemoryLayout.structLayout(ints));
        t("star target", () -> ADDRESS.withTargetLayout(ints));
        t("star by count", () -> MemoryLayout.sequenceLayout(3, JAVA_INT).withElementCount(Long.MAX_VALUE / 4));
        t("star gone", () -> ints.withElementCount(3));
        t("padding has none", () -> MemoryLayout.paddingLayout(Long.MAX_VALUE));
    }

    static void text() {
        Arena a = Arena.ofConfined();
        MemorySegment s = a.allocate(5);
        var le = java.nio.charset.StandardCharsets.UTF_16LE;
        t("utf16 terminator", () -> { s.setString(0, "ab", le); return 1; });
        t("utf16 text", () -> { s.setString(2, "ab", le); return 1; });
        t("utf32 terminator", () -> { a.allocate(9).setString(0, "ab", java.nio.charset.Charset.forName("UTF-32LE")); return 1; });
        t("from empty", () -> a.allocateFrom("").byteSize());
        t("from null charset", () -> a.allocateFrom("a", null));
        t("get null charset", () -> s.getString(100, null));
        t("set null charset", () -> { s.setString(100, "a", null); return 1; });
        t("set null string", () -> { s.setString(100, null); return 1; });
        t("set read-only null", () -> { s.asReadOnly().setString(0, null); return 1; });
        t("lone surrogate", () -> { var z = a.allocate(8); z.setString(0, "\ud800"); return z.get(JAVA_BYTE, 0) + " " + z.get(JAVA_BYTE, 1); });
        t("long string", () -> a.allocateFrom("x".repeat(100000)).getString(0).length());
        t("target over-align", () -> { var z = a.allocate(8, 32); return z.get(ADDRESS.withByteAlignment(32), 0); });
        t("address at index over-align", () -> a.allocate(8, 8).getAtIndex(ADDRESS.withByteAlignment(16), 0));
        t("address at index", () -> { var z = a.allocate(8, 8); z.set(JAVA_LONG, 0, 8); return z.getAtIndex(ADDRESS.withTargetLayout(JAVA_LONG), 0); });
        t("read-only value", () -> { var z = a.allocate(8); z.set(ADDRESS, 0, MemorySegment.NULL.asReadOnly()); return z.get(ADDRESS, 0).isReadOnly(); });
        t("set read-only null address", () -> { s.asReadOnly().set(ADDRESS, 0, null); return 1; });
        t("count null", () -> a.allocate((MemoryLayout) null, -1));
        t("count 0", () -> a.allocate(JAVA_INT, 0).byteSize());
        t("count of over-aligned", () -> a.allocate(MemoryLayout.structLayout(JAVA_INT).withByteAlignment(16), 3));
        t("from null ints", () -> a.allocateFrom(JAVA_INT, (int[]) null));
        t("from null layout", () -> a.allocateFrom((OfInt) null, 1));
        t("from null address", () -> a.allocateFrom(ADDRESS, (MemorySegment) null));
        a.close();
    }

    static void paths() {
        StructLayout inner = MemoryLayout.structLayout(JAVA_INT.withName("x"), JAVA_INT.withName("y"));
        StructLayout outer = MemoryLayout.structLayout(
                JAVA_LONG.withName("id"), MemoryLayout.sequenceLayout(3, inner).withName("pts"), ADDRESS.withName("p").withTargetLayout(inner));
        t("off id", () -> outer.byteOffset(groupElement("id")));
        t("off pts 2 y", () -> outer.byteOffset(groupElement("pts"), sequenceElement(2), groupElement("y")));
        t("off by index", () -> outer.byteOffset(groupElement(1), sequenceElement(1), groupElement(1)));
        t("off empty", () -> outer.byteOffset());
        t("select", () -> outer.select(groupElement("pts"), sequenceElement(0)));
        t("select open", () -> outer.select(groupElement("pts"), sequenceElement(), groupElement("x")));
        t("select range", () -> outer.select(groupElement("pts"), sequenceElement(0, 1), groupElement("x")));
        t("select empty", () -> outer.select().equals(outer));
        t("off open", () -> outer.byteOffset(groupElement("pts"), sequenceElement()));
        t("off range", () -> outer.byteOffset(groupElement("pts"), sequenceElement(0, 1)));
        t("off deref", () -> outer.byteOffset(groupElement("p"), dereferenceElement()));
        t("select deref", () -> outer.select(groupElement("p"), dereferenceElement()));
        t("off missing", () -> outer.byteOffset(groupElement("nope")));
        t("off index 9", () -> outer.byteOffset(groupElement(9)));
        t("off seq 3", () -> outer.byteOffset(groupElement("pts"), sequenceElement(3)));
        t("off seq on struct", () -> outer.byteOffset(sequenceElement(0)));
        t("off group on seq", () -> outer.byteOffset(groupElement("pts"), groupElement("x")));
        t("off group on value", () -> outer.byteOffset(groupElement("id"), groupElement("x")));
        t("off seq on value", () -> outer.byteOffset(groupElement("id"), sequenceElement(0)));
        t("off deref on value", () -> outer.byteOffset(groupElement("id"), dereferenceElement()));
        t("off deref no target", () -> ADDRESS.byteOffset(dereferenceElement()));
        t("group -1", () -> groupElement(-1));
        t("seq elem -1", () -> sequenceElement(-1));
        t("seq range bad", () -> sequenceElement(-1, 1));
        t("seq range step 0", () -> sequenceElement(0, 0));
        t("range start 3", () -> outer.select(groupElement("pts"), sequenceElement(3, 1)));
        t("group null", () -> groupElement((String) null));
        t("off null element", () -> outer.byteOffset((MemoryLayout.PathElement) null));
        t("dup names", () -> MemoryLayout.structLayout(JAVA_INT.withName("a"), JAVA_INT.withName("a")).byteOffset(groupElement("a")));
        t("union off", () -> MemoryLayout.unionLayout(JAVA_INT.withName("a"), JAVA_LONG.withName("b")).byteOffset(groupElement("b")));
        t("element eq", () -> groupElement("a").equals(groupElement("a")) + " " + sequenceElement(1).equals(sequenceElement(1)));
    }

    static void allocators() {
        Arena a = Arena.ofConfined();
        t("alloc layout", () -> a.allocate(MemoryLayout.structLayout(JAVA_LONG, JAVA_INT)).byteSize());
        t("alloc layout count", () -> a.allocate(JAVA_INT, 10).byteSize());
        t("alloc count -1", () -> a.allocate(JAVA_INT, -1));
        t("alloc count max", () -> a.allocate(JAVA_INT, Long.MAX_VALUE));
        t("alloc layout bad", () -> a.allocate(JAVA_INT.withByteAlignment(8), 2));
        t("alloc layout bad single", () -> a.allocate(JAVA_INT.withByteAlignment(8)).byteSize());
        t("alloc null", () -> a.allocate((MemoryLayout) null));
        t("from byte", () -> a.allocateFrom(JAVA_BYTE, (byte) 3).get(JAVA_BYTE, 0));
        t("from int", () -> a.allocateFrom(JAVA_INT, 3).byteSize());
        t("from ints", () -> { var s = a.allocateFrom(JAVA_INT, 3, 4, 5); return s.byteSize() + " " + s.getAtIndex(JAVA_INT, 2); });
        t("from ints empty", () -> a.allocateFrom(JAVA_INT, new int[0]).byteSize());
        t("from ints big", () -> Integer.toHexString(a.allocateFrom(JAVA_INT.withOrder(ByteOrder.BIG_ENDIAN), 1, 2).get(JAVA_INT, 4)));
        t("from ints overaligned", () -> a.allocateFrom(JAVA_INT.withByteAlignment(8), 1, 2).byteSize());
        t("from ints overaligned one", () -> a.allocateFrom(JAVA_INT.withByteAlignment(8), new int[] {1}).byteSize());
        t("from int overaligned", () -> a.allocateFrom(JAVA_INT.withByteAlignment(8), 1).byteSize());
        t("from floats", () -> a.allocateFrom(JAVA_FLOAT, 1f, 2f).getAtIndex(JAVA_FLOAT, 1));
        t("from chars", () -> a.allocateFrom(JAVA_CHAR, 'a', 'b').getAtIndex(JAVA_CHAR, 1));
        t("from shorts", () -> a.allocateFrom(JAVA_SHORT, (short) 1, (short) 2).getAtIndex(JAVA_SHORT, 1));
        t("from longs", () -> a.allocateFrom(JAVA_LONG, 1L, 2L).getAtIndex(JAVA_LONG, 1));
        t("from doubles", () -> a.allocateFrom(JAVA_DOUBLE, 1.0, 2.5).getAtIndex(JAVA_DOUBLE, 1));
        t("from addr", () -> a.allocateFrom(ADDRESS, MemorySegment.NULL).byteSize());

        SegmentAllocator custom = (size, align) -> {
            System.out.println("  custom allocate " + size + " " + align);
            return a.allocate(size, align);
        };
        t("custom default", () -> custom.allocate(5).byteSize());
        t("custom layout", () -> custom.allocate(JAVA_LONG).byteSize());
        t("custom count", () -> custom.allocate(JAVA_SHORT, 3).byteSize());
        t("custom string", () -> custom.allocateFrom("abc").getString(0));
        t("custom utf16", () -> custom.allocateFrom("abc", StandardCharsets.UTF_16LE).byteSize());
        t("custom int", () -> custom.allocateFrom(JAVA_INT, 1).byteSize());
        t("custom ints", () -> custom.allocateFrom(JAVA_INT, 1, 2).byteSize());
        t("custom -1", () -> custom.allocate(-1));
        t("custom count -1", () -> custom.allocate(JAVA_INT, -1));
        MemorySegment small = a.allocate(2, 8);
        SegmentAllocator tiny = (size, align) -> small;
        t("tiny int", () -> tiny.allocateFrom(JAVA_INT, 1));
        t("tiny ints", () -> tiny.allocateFrom(JAVA_INT, 1, 2));
        t("tiny string", () -> tiny.allocateFrom("abc"));
        t("tiny layout", () -> tiny.allocate(JAVA_LONG).byteSize());
        SegmentAllocator readOnly = (size, align) -> a.allocate(size, align).asReadOnly();
        t("ro int", () -> readOnly.allocateFrom(JAVA_INT, 1));
        t("ro ints", () -> readOnly.allocateFrom(JAVA_INT, 1, 2));
        t("ro string", () -> readOnly.allocateFrom("abc"));
        SegmentAllocator large = (size, align) -> a.allocate(size + 8, align);
        t("large int", () -> large.allocateFrom(JAVA_INT, 1).byteSize());
        t("large ints", () -> large.allocateFrom(JAVA_INT, 1, 2).byteSize());
        t("large string", () -> large.allocateFrom("abc").byteSize());
        a.close();
    }

    /** Says which of the two allocate methods that {@code allocateFrom} could call it got. */
    static class Noting implements SegmentAllocator {
        final Arena arena = Arena.ofConfined();
        MemorySegment last;

        MemorySegment give(long size, long align) {
            return arena.allocate(size, align);
        }

        @Override
        public MemorySegment allocate(long size, long align) {
            System.out.println("  noting allocate " + size + " " + align);
            return last = give(size, align);
        }

        @Override
        public MemorySegment allocate(MemoryLayout layout) {
            System.out.println("  noting allocate layout " + layout);
            return SegmentAllocator.super.allocate(layout);
        }
    }

    /** {@code allocateFrom(AddressLayout, MemorySegment)} against an allocator of the program's. */
    static void addressFrom() {
        Noting n = new Noting();
        MemorySegment holder = n.arena.allocate(8, 8);
        holder.set(JAVA_LONG, 0, 0x0102030405060708L);
        MemorySegment value = holder.get(ADDRESS, 0);
        Arena closed = Arena.ofConfined();
        MemorySegment stale = closed.allocate(8);
        closed.close();
        t("address from", () -> {
            MemorySegment s = n.allocateFrom(ADDRESS, value);
            return (s == n.last) + " " + s.byteSize() + " " + s.get(JAVA_LONG, 0);
        });
        t("address from null layout", () -> n.allocateFrom((AddressLayout) null, value));
        t("address from null value", () -> n.allocateFrom(ADDRESS, (MemorySegment) null));
        t("address from two nulls", () -> n.allocateFrom((AddressLayout) null, (MemorySegment) null));
        t("address from closed value", () -> n.allocateFrom(ADDRESS, stale).get(ADDRESS, 0).address() == stale.address());
        t("address from swapped over-aligned", () -> n.allocateFrom(
                ADDRESS.withOrder(ByteOrder.BIG_ENDIAN).withByteAlignment(16), value).get(JAVA_BYTE, 0));
        t("address from unaligned", () -> n.allocateFrom(ADDRESS.withByteAlignment(1), value).byteSize());

        // A JVM's message for this one names a local variable, which a compiled program does not.
        Noting none = new Noting() {
            @Override MemorySegment give(long size, long align) { return null; }
        };
        t("address from no segment", () -> {
            try {
                return none.allocateFrom(ADDRESS, value);
            } catch (NullPointerException e) {
                return "NullPointerException";
            }
        });
        SegmentAllocator large = (size, align) -> n.arena.allocate(24, 8);
        t("address from large", () -> large.allocateFrom(ADDRESS, value).byteSize());
        MemorySegment small = n.arena.allocate(4, 8);
        SegmentAllocator tiny = (size, align) -> small;
        t("address from tiny", () -> tiny.allocateFrom(ADDRESS, value));
        SegmentAllocator odd = (size, align) -> n.arena.allocate(16, 16).asSlice(1, 8);
        t("address from misaligned", () -> odd.allocateFrom(ADDRESS, value));
        SegmentAllocator readOnly = (size, align) -> n.arena.allocate(size, align).asReadOnly();
        t("address from read-only", () -> readOnly.allocateFrom(ADDRESS, value));
        SegmentAllocator gone = (size, align) -> stale;
        t("address from closed segment", () -> gone.allocateFrom(ADDRESS, value));
        n.arena.close();
    }
}
