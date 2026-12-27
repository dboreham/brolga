import java.lang.invoke.MethodHandles;
import java.lang.invoke.VarHandle;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;

/**
 * Every view of {@code MethodHandles.byteBufferViewVarHandle} with every access mode, on
 * read-only, sliced, limited and wrapped heap buffers at aligned and unaligned positions. There
 * are no direct buffers here (issue #51). Each access runs on a handle in a {@code static final} field and again on one that only the run knows.
 */
public class BufferViewModes {
    private static final VarHandle SHORT_BIG =
            MethodHandles.byteBufferViewVarHandle(short[].class, ByteOrder.BIG_ENDIAN);
    private static final VarHandle SHORT_LITTLE =
            MethodHandles.byteBufferViewVarHandle(short[].class, ByteOrder.LITTLE_ENDIAN);
    private static final VarHandle CHAR_BIG =
            MethodHandles.byteBufferViewVarHandle(char[].class, ByteOrder.BIG_ENDIAN);
    private static final VarHandle CHAR_LITTLE =
            MethodHandles.byteBufferViewVarHandle(char[].class, ByteOrder.LITTLE_ENDIAN);
    private static final VarHandle INT_BIG =
            MethodHandles.byteBufferViewVarHandle(int[].class, ByteOrder.BIG_ENDIAN);
    private static final VarHandle INT_LITTLE =
            MethodHandles.byteBufferViewVarHandle(int[].class, ByteOrder.LITTLE_ENDIAN);
    private static final VarHandle LONG_BIG =
            MethodHandles.byteBufferViewVarHandle(long[].class, ByteOrder.BIG_ENDIAN);
    private static final VarHandle LONG_LITTLE =
            MethodHandles.byteBufferViewVarHandle(long[].class, ByteOrder.LITTLE_ENDIAN);
    private static final VarHandle FLOAT_BIG =
            MethodHandles.byteBufferViewVarHandle(float[].class, ByteOrder.BIG_ENDIAN);
    private static final VarHandle FLOAT_LITTLE =
            MethodHandles.byteBufferViewVarHandle(float[].class, ByteOrder.LITTLE_ENDIAN);
    private static final VarHandle DOUBLE_BIG =
            MethodHandles.byteBufferViewVarHandle(double[].class, ByteOrder.BIG_ENDIAN);
    private static final VarHandle DOUBLE_LITTLE =
            MethodHandles.byteBufferViewVarHandle(double[].class, ByteOrder.LITTLE_ENDIAN);

    interface Access {
        Object run(ByteBuffer b, int i);
    }

    private static final String[] KINDS = {
        "heap", "read-only", "slice", "read-only slice", "limit", "wrap with offset", "little-endian duplicate"
    };

    /** A buffer of 24 bytes of its own, fewer where it is sliced or limited. */
    private static ByteBuffer make(int kind) {
        var b = ByteBuffer.allocate(24);
        for (int i = 0; i < 24; i++) {
            b.put(i, (byte) (i * 37 + 1));
        }
        return switch (kind) {
            case 1 -> b.asReadOnlyBuffer();
            case 2 -> b.position(3).limit(20).slice();
            case 3 -> b.position(5).slice().asReadOnlyBuffer();
            case 4 -> b.limit(17);
            case 5 -> ByteBuffer.wrap(b.array(), 3, 15);
            case 6 -> b.duplicate().order(ByteOrder.LITTLE_ENDIAN);
            default -> b;
        };
    }

    private static final int[] INDEXES = {-1, 0, 1, 2, 4, 5, 8, 9, 13, 14, 15, 16, 17, 22, 23, Integer.MIN_VALUE, Integer.MAX_VALUE};

    private static void walk(String what, Access access) {
        for (int kind = 0; kind < KINDS.length; kind++) {
            var line = new StringBuilder(what).append(' ').append(KINDS[kind]).append(':');
            String last = null;
            for (int index : INDEXES) {
                var b = make(kind);
                String result;
                try {
                    result = String.valueOf(access.run(b, index));
                    int sum = 0;
                    for (int i = 0; i < b.limit(); i++) {
                        sum = sum * 31 + b.get(i);
                    }
                    result += " " + sum;
                } catch (NullPointerException e) {
                    result = "NPE";
                } catch (RuntimeException e) {
                    result = e.getClass().getSimpleName() + " " + e.getMessage();
                    // Said once for a mode that the buffer never has.
                    if (result.equals(last)) {
                        continue;
                    }
                }
                last = result;
                line.append(" [").append(index).append("] ").append(result).append(';');
            }
            System.out.println(line);
        }
    }

    /** What the view holds at {@code i}, by the plain read. */
    private static short heldShort(ByteBuffer b, int i, VarHandle h) {
        return (short) h.get(b, i);
    }

    private static char heldChar(ByteBuffer b, int i, VarHandle h) {
        return (char) h.get(b, i);
    }

    private static int heldInt(ByteBuffer b, int i, VarHandle h) {
        return (int) h.get(b, i);
    }

    private static long heldLong(ByteBuffer b, int i, VarHandle h) {
        return (long) h.get(b, i);
    }

    private static float heldFloat(ByteBuffer b, int i, VarHandle h) {
        return (float) h.get(b, i);
    }

    private static double heldDouble(ByteBuffer b, int i, VarHandle h) {
        return (double) h.get(b, i);
    }

    private static void constantShortBig() {
        walk("constant ShortBig get", (b, i) -> (short) SHORT_BIG.get(b, i));
        walk("constant ShortBig getVolatile", (b, i) -> (short) SHORT_BIG.getVolatile(b, i));
        walk("constant ShortBig getAcquire", (b, i) -> (short) SHORT_BIG.getAcquire(b, i));
        walk("constant ShortBig getOpaque", (b, i) -> (short) SHORT_BIG.getOpaque(b, i));
        walk("constant ShortBig set", (b, i) -> { SHORT_BIG.set(b, i, (short) 0x1234); return "set"; });
        walk("constant ShortBig setVolatile", (b, i) -> { SHORT_BIG.setVolatile(b, i, (short) 0x1234); return "set"; });
        walk("constant ShortBig setRelease", (b, i) -> { SHORT_BIG.setRelease(b, i, (short) 0x1234); return "set"; });
        walk("constant ShortBig setOpaque", (b, i) -> { SHORT_BIG.setOpaque(b, i, (short) 0x1234); return "set"; });
        walk("constant ShortBig compareAndSet", (b, i) -> SHORT_BIG.compareAndSet(b, i, (short) 0x1234, (short) -2));
        walk("constant ShortBig weakCompareAndSetPlain", (b, i) -> SHORT_BIG.weakCompareAndSetPlain(b, i, (short) 0x1234, (short) -2));
        walk("constant ShortBig weakCompareAndSet", (b, i) -> SHORT_BIG.weakCompareAndSet(b, i, (short) 0x1234, (short) -2));
        walk("constant ShortBig weakCompareAndSetAcquire", (b, i) -> SHORT_BIG.weakCompareAndSetAcquire(b, i, (short) 0x1234, (short) -2));
        walk("constant ShortBig weakCompareAndSetRelease", (b, i) -> SHORT_BIG.weakCompareAndSetRelease(b, i, (short) 0x1234, (short) -2));
        walk("constant ShortBig compareAndExchange", (b, i) -> (short) SHORT_BIG.compareAndExchange(b, i, (short) 0x1234, (short) -2));
        walk("constant ShortBig compareAndExchangeAcquire", (b, i) -> (short) SHORT_BIG.compareAndExchangeAcquire(b, i, (short) 0x1234, (short) -2));
        walk("constant ShortBig compareAndExchangeRelease", (b, i) -> (short) SHORT_BIG.compareAndExchangeRelease(b, i, (short) 0x1234, (short) -2));
        walk("constant ShortBig getAndSet", (b, i) -> (short) SHORT_BIG.getAndSet(b, i, (short) 0x1234));
        walk("constant ShortBig getAndSetAcquire", (b, i) -> (short) SHORT_BIG.getAndSetAcquire(b, i, (short) 0x1234));
        walk("constant ShortBig getAndSetRelease", (b, i) -> (short) SHORT_BIG.getAndSetRelease(b, i, (short) 0x1234));
        walk("constant ShortBig getAndAdd", (b, i) -> (short) SHORT_BIG.getAndAdd(b, i, (short) 0x1234));
        walk("constant ShortBig getAndAddAcquire", (b, i) -> (short) SHORT_BIG.getAndAddAcquire(b, i, (short) 0x1234));
        walk("constant ShortBig getAndAddRelease", (b, i) -> (short) SHORT_BIG.getAndAddRelease(b, i, (short) 0x1234));
        walk("constant ShortBig getAndBitwiseOr", (b, i) -> (short) SHORT_BIG.getAndBitwiseOr(b, i, (short) 0x1234));
        walk("constant ShortBig getAndBitwiseOrAcquire", (b, i) -> (short) SHORT_BIG.getAndBitwiseOrAcquire(b, i, (short) 0x1234));
        walk("constant ShortBig getAndBitwiseOrRelease", (b, i) -> (short) SHORT_BIG.getAndBitwiseOrRelease(b, i, (short) 0x1234));
        walk("constant ShortBig getAndBitwiseAnd", (b, i) -> (short) SHORT_BIG.getAndBitwiseAnd(b, i, (short) 0x1234));
        walk("constant ShortBig getAndBitwiseAndAcquire", (b, i) -> (short) SHORT_BIG.getAndBitwiseAndAcquire(b, i, (short) 0x1234));
        walk("constant ShortBig getAndBitwiseAndRelease", (b, i) -> (short) SHORT_BIG.getAndBitwiseAndRelease(b, i, (short) 0x1234));
        walk("constant ShortBig getAndBitwiseXor", (b, i) -> (short) SHORT_BIG.getAndBitwiseXor(b, i, (short) 0x1234));
        walk("constant ShortBig getAndBitwiseXorAcquire", (b, i) -> (short) SHORT_BIG.getAndBitwiseXorAcquire(b, i, (short) 0x1234));
        walk("constant ShortBig getAndBitwiseXorRelease", (b, i) -> (short) SHORT_BIG.getAndBitwiseXorRelease(b, i, (short) 0x1234));
    }

    private static void computedShortBig(VarHandle h) {
        walk("computed ShortBig get", (b, i) -> (short) h.get(b, i));
        walk("computed ShortBig getVolatile", (b, i) -> (short) h.getVolatile(b, i));
        walk("computed ShortBig getAcquire", (b, i) -> (short) h.getAcquire(b, i));
        walk("computed ShortBig getOpaque", (b, i) -> (short) h.getOpaque(b, i));
        walk("computed ShortBig set", (b, i) -> { h.set(b, i, (short) 0x1234); return "set"; });
        walk("computed ShortBig setVolatile", (b, i) -> { h.setVolatile(b, i, (short) 0x1234); return "set"; });
        walk("computed ShortBig setRelease", (b, i) -> { h.setRelease(b, i, (short) 0x1234); return "set"; });
        walk("computed ShortBig setOpaque", (b, i) -> { h.setOpaque(b, i, (short) 0x1234); return "set"; });
        walk("computed ShortBig compareAndSet", (b, i) -> h.compareAndSet(b, i, (short) 0x1234, (short) -2));
        walk("computed ShortBig weakCompareAndSetPlain", (b, i) -> h.weakCompareAndSetPlain(b, i, (short) 0x1234, (short) -2));
        walk("computed ShortBig weakCompareAndSet", (b, i) -> h.weakCompareAndSet(b, i, (short) 0x1234, (short) -2));
        walk("computed ShortBig weakCompareAndSetAcquire", (b, i) -> h.weakCompareAndSetAcquire(b, i, (short) 0x1234, (short) -2));
        walk("computed ShortBig weakCompareAndSetRelease", (b, i) -> h.weakCompareAndSetRelease(b, i, (short) 0x1234, (short) -2));
        walk("computed ShortBig compareAndExchange", (b, i) -> (short) h.compareAndExchange(b, i, (short) 0x1234, (short) -2));
        walk("computed ShortBig compareAndExchangeAcquire", (b, i) -> (short) h.compareAndExchangeAcquire(b, i, (short) 0x1234, (short) -2));
        walk("computed ShortBig compareAndExchangeRelease", (b, i) -> (short) h.compareAndExchangeRelease(b, i, (short) 0x1234, (short) -2));
        walk("computed ShortBig getAndSet", (b, i) -> (short) h.getAndSet(b, i, (short) 0x1234));
        walk("computed ShortBig getAndSetAcquire", (b, i) -> (short) h.getAndSetAcquire(b, i, (short) 0x1234));
        walk("computed ShortBig getAndSetRelease", (b, i) -> (short) h.getAndSetRelease(b, i, (short) 0x1234));
        walk("computed ShortBig getAndAdd", (b, i) -> (short) h.getAndAdd(b, i, (short) 0x1234));
        walk("computed ShortBig getAndAddAcquire", (b, i) -> (short) h.getAndAddAcquire(b, i, (short) 0x1234));
        walk("computed ShortBig getAndAddRelease", (b, i) -> (short) h.getAndAddRelease(b, i, (short) 0x1234));
        walk("computed ShortBig getAndBitwiseOr", (b, i) -> (short) h.getAndBitwiseOr(b, i, (short) 0x1234));
        walk("computed ShortBig getAndBitwiseOrAcquire", (b, i) -> (short) h.getAndBitwiseOrAcquire(b, i, (short) 0x1234));
        walk("computed ShortBig getAndBitwiseOrRelease", (b, i) -> (short) h.getAndBitwiseOrRelease(b, i, (short) 0x1234));
        walk("computed ShortBig getAndBitwiseAnd", (b, i) -> (short) h.getAndBitwiseAnd(b, i, (short) 0x1234));
        walk("computed ShortBig getAndBitwiseAndAcquire", (b, i) -> (short) h.getAndBitwiseAndAcquire(b, i, (short) 0x1234));
        walk("computed ShortBig getAndBitwiseAndRelease", (b, i) -> (short) h.getAndBitwiseAndRelease(b, i, (short) 0x1234));
        walk("computed ShortBig getAndBitwiseXor", (b, i) -> (short) h.getAndBitwiseXor(b, i, (short) 0x1234));
        walk("computed ShortBig getAndBitwiseXorAcquire", (b, i) -> (short) h.getAndBitwiseXorAcquire(b, i, (short) 0x1234));
        walk("computed ShortBig getAndBitwiseXorRelease", (b, i) -> (short) h.getAndBitwiseXorRelease(b, i, (short) 0x1234));
    }

    private static void constantShortLittle() {
        walk("constant ShortLittle get", (b, i) -> (short) SHORT_LITTLE.get(b, i));
        walk("constant ShortLittle getVolatile", (b, i) -> (short) SHORT_LITTLE.getVolatile(b, i));
        walk("constant ShortLittle getAcquire", (b, i) -> (short) SHORT_LITTLE.getAcquire(b, i));
        walk("constant ShortLittle getOpaque", (b, i) -> (short) SHORT_LITTLE.getOpaque(b, i));
        walk("constant ShortLittle set", (b, i) -> { SHORT_LITTLE.set(b, i, (short) 0x1234); return "set"; });
        walk("constant ShortLittle setVolatile", (b, i) -> { SHORT_LITTLE.setVolatile(b, i, (short) 0x1234); return "set"; });
        walk("constant ShortLittle setRelease", (b, i) -> { SHORT_LITTLE.setRelease(b, i, (short) 0x1234); return "set"; });
        walk("constant ShortLittle setOpaque", (b, i) -> { SHORT_LITTLE.setOpaque(b, i, (short) 0x1234); return "set"; });
        walk("constant ShortLittle compareAndSet", (b, i) -> SHORT_LITTLE.compareAndSet(b, i, (short) 0x1234, (short) -2));
        walk("constant ShortLittle weakCompareAndSetPlain", (b, i) -> SHORT_LITTLE.weakCompareAndSetPlain(b, i, (short) 0x1234, (short) -2));
        walk("constant ShortLittle weakCompareAndSet", (b, i) -> SHORT_LITTLE.weakCompareAndSet(b, i, (short) 0x1234, (short) -2));
        walk("constant ShortLittle weakCompareAndSetAcquire", (b, i) -> SHORT_LITTLE.weakCompareAndSetAcquire(b, i, (short) 0x1234, (short) -2));
        walk("constant ShortLittle weakCompareAndSetRelease", (b, i) -> SHORT_LITTLE.weakCompareAndSetRelease(b, i, (short) 0x1234, (short) -2));
        walk("constant ShortLittle compareAndExchange", (b, i) -> (short) SHORT_LITTLE.compareAndExchange(b, i, (short) 0x1234, (short) -2));
        walk("constant ShortLittle compareAndExchangeAcquire", (b, i) -> (short) SHORT_LITTLE.compareAndExchangeAcquire(b, i, (short) 0x1234, (short) -2));
        walk("constant ShortLittle compareAndExchangeRelease", (b, i) -> (short) SHORT_LITTLE.compareAndExchangeRelease(b, i, (short) 0x1234, (short) -2));
        walk("constant ShortLittle getAndSet", (b, i) -> (short) SHORT_LITTLE.getAndSet(b, i, (short) 0x1234));
        walk("constant ShortLittle getAndSetAcquire", (b, i) -> (short) SHORT_LITTLE.getAndSetAcquire(b, i, (short) 0x1234));
        walk("constant ShortLittle getAndSetRelease", (b, i) -> (short) SHORT_LITTLE.getAndSetRelease(b, i, (short) 0x1234));
        walk("constant ShortLittle getAndAdd", (b, i) -> (short) SHORT_LITTLE.getAndAdd(b, i, (short) 0x1234));
        walk("constant ShortLittle getAndAddAcquire", (b, i) -> (short) SHORT_LITTLE.getAndAddAcquire(b, i, (short) 0x1234));
        walk("constant ShortLittle getAndAddRelease", (b, i) -> (short) SHORT_LITTLE.getAndAddRelease(b, i, (short) 0x1234));
        walk("constant ShortLittle getAndBitwiseOr", (b, i) -> (short) SHORT_LITTLE.getAndBitwiseOr(b, i, (short) 0x1234));
        walk("constant ShortLittle getAndBitwiseOrAcquire", (b, i) -> (short) SHORT_LITTLE.getAndBitwiseOrAcquire(b, i, (short) 0x1234));
        walk("constant ShortLittle getAndBitwiseOrRelease", (b, i) -> (short) SHORT_LITTLE.getAndBitwiseOrRelease(b, i, (short) 0x1234));
        walk("constant ShortLittle getAndBitwiseAnd", (b, i) -> (short) SHORT_LITTLE.getAndBitwiseAnd(b, i, (short) 0x1234));
        walk("constant ShortLittle getAndBitwiseAndAcquire", (b, i) -> (short) SHORT_LITTLE.getAndBitwiseAndAcquire(b, i, (short) 0x1234));
        walk("constant ShortLittle getAndBitwiseAndRelease", (b, i) -> (short) SHORT_LITTLE.getAndBitwiseAndRelease(b, i, (short) 0x1234));
        walk("constant ShortLittle getAndBitwiseXor", (b, i) -> (short) SHORT_LITTLE.getAndBitwiseXor(b, i, (short) 0x1234));
        walk("constant ShortLittle getAndBitwiseXorAcquire", (b, i) -> (short) SHORT_LITTLE.getAndBitwiseXorAcquire(b, i, (short) 0x1234));
        walk("constant ShortLittle getAndBitwiseXorRelease", (b, i) -> (short) SHORT_LITTLE.getAndBitwiseXorRelease(b, i, (short) 0x1234));
    }

    private static void computedShortLittle(VarHandle h) {
        walk("computed ShortLittle get", (b, i) -> (short) h.get(b, i));
        walk("computed ShortLittle getVolatile", (b, i) -> (short) h.getVolatile(b, i));
        walk("computed ShortLittle getAcquire", (b, i) -> (short) h.getAcquire(b, i));
        walk("computed ShortLittle getOpaque", (b, i) -> (short) h.getOpaque(b, i));
        walk("computed ShortLittle set", (b, i) -> { h.set(b, i, (short) 0x1234); return "set"; });
        walk("computed ShortLittle setVolatile", (b, i) -> { h.setVolatile(b, i, (short) 0x1234); return "set"; });
        walk("computed ShortLittle setRelease", (b, i) -> { h.setRelease(b, i, (short) 0x1234); return "set"; });
        walk("computed ShortLittle setOpaque", (b, i) -> { h.setOpaque(b, i, (short) 0x1234); return "set"; });
        walk("computed ShortLittle compareAndSet", (b, i) -> h.compareAndSet(b, i, (short) 0x1234, (short) -2));
        walk("computed ShortLittle weakCompareAndSetPlain", (b, i) -> h.weakCompareAndSetPlain(b, i, (short) 0x1234, (short) -2));
        walk("computed ShortLittle weakCompareAndSet", (b, i) -> h.weakCompareAndSet(b, i, (short) 0x1234, (short) -2));
        walk("computed ShortLittle weakCompareAndSetAcquire", (b, i) -> h.weakCompareAndSetAcquire(b, i, (short) 0x1234, (short) -2));
        walk("computed ShortLittle weakCompareAndSetRelease", (b, i) -> h.weakCompareAndSetRelease(b, i, (short) 0x1234, (short) -2));
        walk("computed ShortLittle compareAndExchange", (b, i) -> (short) h.compareAndExchange(b, i, (short) 0x1234, (short) -2));
        walk("computed ShortLittle compareAndExchangeAcquire", (b, i) -> (short) h.compareAndExchangeAcquire(b, i, (short) 0x1234, (short) -2));
        walk("computed ShortLittle compareAndExchangeRelease", (b, i) -> (short) h.compareAndExchangeRelease(b, i, (short) 0x1234, (short) -2));
        walk("computed ShortLittle getAndSet", (b, i) -> (short) h.getAndSet(b, i, (short) 0x1234));
        walk("computed ShortLittle getAndSetAcquire", (b, i) -> (short) h.getAndSetAcquire(b, i, (short) 0x1234));
        walk("computed ShortLittle getAndSetRelease", (b, i) -> (short) h.getAndSetRelease(b, i, (short) 0x1234));
        walk("computed ShortLittle getAndAdd", (b, i) -> (short) h.getAndAdd(b, i, (short) 0x1234));
        walk("computed ShortLittle getAndAddAcquire", (b, i) -> (short) h.getAndAddAcquire(b, i, (short) 0x1234));
        walk("computed ShortLittle getAndAddRelease", (b, i) -> (short) h.getAndAddRelease(b, i, (short) 0x1234));
        walk("computed ShortLittle getAndBitwiseOr", (b, i) -> (short) h.getAndBitwiseOr(b, i, (short) 0x1234));
        walk("computed ShortLittle getAndBitwiseOrAcquire", (b, i) -> (short) h.getAndBitwiseOrAcquire(b, i, (short) 0x1234));
        walk("computed ShortLittle getAndBitwiseOrRelease", (b, i) -> (short) h.getAndBitwiseOrRelease(b, i, (short) 0x1234));
        walk("computed ShortLittle getAndBitwiseAnd", (b, i) -> (short) h.getAndBitwiseAnd(b, i, (short) 0x1234));
        walk("computed ShortLittle getAndBitwiseAndAcquire", (b, i) -> (short) h.getAndBitwiseAndAcquire(b, i, (short) 0x1234));
        walk("computed ShortLittle getAndBitwiseAndRelease", (b, i) -> (short) h.getAndBitwiseAndRelease(b, i, (short) 0x1234));
        walk("computed ShortLittle getAndBitwiseXor", (b, i) -> (short) h.getAndBitwiseXor(b, i, (short) 0x1234));
        walk("computed ShortLittle getAndBitwiseXorAcquire", (b, i) -> (short) h.getAndBitwiseXorAcquire(b, i, (short) 0x1234));
        walk("computed ShortLittle getAndBitwiseXorRelease", (b, i) -> (short) h.getAndBitwiseXorRelease(b, i, (short) 0x1234));
    }

    private static void constantCharBig() {
        walk("constant CharBig get", (b, i) -> (char) CHAR_BIG.get(b, i));
        walk("constant CharBig getVolatile", (b, i) -> (char) CHAR_BIG.getVolatile(b, i));
        walk("constant CharBig getAcquire", (b, i) -> (char) CHAR_BIG.getAcquire(b, i));
        walk("constant CharBig getOpaque", (b, i) -> (char) CHAR_BIG.getOpaque(b, i));
        walk("constant CharBig set", (b, i) -> { CHAR_BIG.set(b, i, 'x'); return "set"; });
        walk("constant CharBig setVolatile", (b, i) -> { CHAR_BIG.setVolatile(b, i, 'x'); return "set"; });
        walk("constant CharBig setRelease", (b, i) -> { CHAR_BIG.setRelease(b, i, 'x'); return "set"; });
        walk("constant CharBig setOpaque", (b, i) -> { CHAR_BIG.setOpaque(b, i, 'x'); return "set"; });
        walk("constant CharBig compareAndSet", (b, i) -> CHAR_BIG.compareAndSet(b, i, 'x', (char) 65534));
        walk("constant CharBig weakCompareAndSetPlain", (b, i) -> CHAR_BIG.weakCompareAndSetPlain(b, i, 'x', (char) 65534));
        walk("constant CharBig weakCompareAndSet", (b, i) -> CHAR_BIG.weakCompareAndSet(b, i, 'x', (char) 65534));
        walk("constant CharBig weakCompareAndSetAcquire", (b, i) -> CHAR_BIG.weakCompareAndSetAcquire(b, i, 'x', (char) 65534));
        walk("constant CharBig weakCompareAndSetRelease", (b, i) -> CHAR_BIG.weakCompareAndSetRelease(b, i, 'x', (char) 65534));
        walk("constant CharBig compareAndExchange", (b, i) -> (char) CHAR_BIG.compareAndExchange(b, i, 'x', (char) 65534));
        walk("constant CharBig compareAndExchangeAcquire", (b, i) -> (char) CHAR_BIG.compareAndExchangeAcquire(b, i, 'x', (char) 65534));
        walk("constant CharBig compareAndExchangeRelease", (b, i) -> (char) CHAR_BIG.compareAndExchangeRelease(b, i, 'x', (char) 65534));
        walk("constant CharBig getAndSet", (b, i) -> (char) CHAR_BIG.getAndSet(b, i, 'x'));
        walk("constant CharBig getAndSetAcquire", (b, i) -> (char) CHAR_BIG.getAndSetAcquire(b, i, 'x'));
        walk("constant CharBig getAndSetRelease", (b, i) -> (char) CHAR_BIG.getAndSetRelease(b, i, 'x'));
        walk("constant CharBig getAndAdd", (b, i) -> (char) CHAR_BIG.getAndAdd(b, i, 'x'));
        walk("constant CharBig getAndAddAcquire", (b, i) -> (char) CHAR_BIG.getAndAddAcquire(b, i, 'x'));
        walk("constant CharBig getAndAddRelease", (b, i) -> (char) CHAR_BIG.getAndAddRelease(b, i, 'x'));
        walk("constant CharBig getAndBitwiseOr", (b, i) -> (char) CHAR_BIG.getAndBitwiseOr(b, i, 'x'));
        walk("constant CharBig getAndBitwiseOrAcquire", (b, i) -> (char) CHAR_BIG.getAndBitwiseOrAcquire(b, i, 'x'));
        walk("constant CharBig getAndBitwiseOrRelease", (b, i) -> (char) CHAR_BIG.getAndBitwiseOrRelease(b, i, 'x'));
        walk("constant CharBig getAndBitwiseAnd", (b, i) -> (char) CHAR_BIG.getAndBitwiseAnd(b, i, 'x'));
        walk("constant CharBig getAndBitwiseAndAcquire", (b, i) -> (char) CHAR_BIG.getAndBitwiseAndAcquire(b, i, 'x'));
        walk("constant CharBig getAndBitwiseAndRelease", (b, i) -> (char) CHAR_BIG.getAndBitwiseAndRelease(b, i, 'x'));
        walk("constant CharBig getAndBitwiseXor", (b, i) -> (char) CHAR_BIG.getAndBitwiseXor(b, i, 'x'));
        walk("constant CharBig getAndBitwiseXorAcquire", (b, i) -> (char) CHAR_BIG.getAndBitwiseXorAcquire(b, i, 'x'));
        walk("constant CharBig getAndBitwiseXorRelease", (b, i) -> (char) CHAR_BIG.getAndBitwiseXorRelease(b, i, 'x'));
    }

    private static void computedCharBig(VarHandle h) {
        walk("computed CharBig get", (b, i) -> (char) h.get(b, i));
        walk("computed CharBig getVolatile", (b, i) -> (char) h.getVolatile(b, i));
        walk("computed CharBig getAcquire", (b, i) -> (char) h.getAcquire(b, i));
        walk("computed CharBig getOpaque", (b, i) -> (char) h.getOpaque(b, i));
        walk("computed CharBig set", (b, i) -> { h.set(b, i, 'x'); return "set"; });
        walk("computed CharBig setVolatile", (b, i) -> { h.setVolatile(b, i, 'x'); return "set"; });
        walk("computed CharBig setRelease", (b, i) -> { h.setRelease(b, i, 'x'); return "set"; });
        walk("computed CharBig setOpaque", (b, i) -> { h.setOpaque(b, i, 'x'); return "set"; });
        walk("computed CharBig compareAndSet", (b, i) -> h.compareAndSet(b, i, 'x', (char) 65534));
        walk("computed CharBig weakCompareAndSetPlain", (b, i) -> h.weakCompareAndSetPlain(b, i, 'x', (char) 65534));
        walk("computed CharBig weakCompareAndSet", (b, i) -> h.weakCompareAndSet(b, i, 'x', (char) 65534));
        walk("computed CharBig weakCompareAndSetAcquire", (b, i) -> h.weakCompareAndSetAcquire(b, i, 'x', (char) 65534));
        walk("computed CharBig weakCompareAndSetRelease", (b, i) -> h.weakCompareAndSetRelease(b, i, 'x', (char) 65534));
        walk("computed CharBig compareAndExchange", (b, i) -> (char) h.compareAndExchange(b, i, 'x', (char) 65534));
        walk("computed CharBig compareAndExchangeAcquire", (b, i) -> (char) h.compareAndExchangeAcquire(b, i, 'x', (char) 65534));
        walk("computed CharBig compareAndExchangeRelease", (b, i) -> (char) h.compareAndExchangeRelease(b, i, 'x', (char) 65534));
        walk("computed CharBig getAndSet", (b, i) -> (char) h.getAndSet(b, i, 'x'));
        walk("computed CharBig getAndSetAcquire", (b, i) -> (char) h.getAndSetAcquire(b, i, 'x'));
        walk("computed CharBig getAndSetRelease", (b, i) -> (char) h.getAndSetRelease(b, i, 'x'));
        walk("computed CharBig getAndAdd", (b, i) -> (char) h.getAndAdd(b, i, 'x'));
        walk("computed CharBig getAndAddAcquire", (b, i) -> (char) h.getAndAddAcquire(b, i, 'x'));
        walk("computed CharBig getAndAddRelease", (b, i) -> (char) h.getAndAddRelease(b, i, 'x'));
        walk("computed CharBig getAndBitwiseOr", (b, i) -> (char) h.getAndBitwiseOr(b, i, 'x'));
        walk("computed CharBig getAndBitwiseOrAcquire", (b, i) -> (char) h.getAndBitwiseOrAcquire(b, i, 'x'));
        walk("computed CharBig getAndBitwiseOrRelease", (b, i) -> (char) h.getAndBitwiseOrRelease(b, i, 'x'));
        walk("computed CharBig getAndBitwiseAnd", (b, i) -> (char) h.getAndBitwiseAnd(b, i, 'x'));
        walk("computed CharBig getAndBitwiseAndAcquire", (b, i) -> (char) h.getAndBitwiseAndAcquire(b, i, 'x'));
        walk("computed CharBig getAndBitwiseAndRelease", (b, i) -> (char) h.getAndBitwiseAndRelease(b, i, 'x'));
        walk("computed CharBig getAndBitwiseXor", (b, i) -> (char) h.getAndBitwiseXor(b, i, 'x'));
        walk("computed CharBig getAndBitwiseXorAcquire", (b, i) -> (char) h.getAndBitwiseXorAcquire(b, i, 'x'));
        walk("computed CharBig getAndBitwiseXorRelease", (b, i) -> (char) h.getAndBitwiseXorRelease(b, i, 'x'));
    }

    private static void constantCharLittle() {
        walk("constant CharLittle get", (b, i) -> (char) CHAR_LITTLE.get(b, i));
        walk("constant CharLittle getVolatile", (b, i) -> (char) CHAR_LITTLE.getVolatile(b, i));
        walk("constant CharLittle getAcquire", (b, i) -> (char) CHAR_LITTLE.getAcquire(b, i));
        walk("constant CharLittle getOpaque", (b, i) -> (char) CHAR_LITTLE.getOpaque(b, i));
        walk("constant CharLittle set", (b, i) -> { CHAR_LITTLE.set(b, i, 'x'); return "set"; });
        walk("constant CharLittle setVolatile", (b, i) -> { CHAR_LITTLE.setVolatile(b, i, 'x'); return "set"; });
        walk("constant CharLittle setRelease", (b, i) -> { CHAR_LITTLE.setRelease(b, i, 'x'); return "set"; });
        walk("constant CharLittle setOpaque", (b, i) -> { CHAR_LITTLE.setOpaque(b, i, 'x'); return "set"; });
        walk("constant CharLittle compareAndSet", (b, i) -> CHAR_LITTLE.compareAndSet(b, i, 'x', (char) 65534));
        walk("constant CharLittle weakCompareAndSetPlain", (b, i) -> CHAR_LITTLE.weakCompareAndSetPlain(b, i, 'x', (char) 65534));
        walk("constant CharLittle weakCompareAndSet", (b, i) -> CHAR_LITTLE.weakCompareAndSet(b, i, 'x', (char) 65534));
        walk("constant CharLittle weakCompareAndSetAcquire", (b, i) -> CHAR_LITTLE.weakCompareAndSetAcquire(b, i, 'x', (char) 65534));
        walk("constant CharLittle weakCompareAndSetRelease", (b, i) -> CHAR_LITTLE.weakCompareAndSetRelease(b, i, 'x', (char) 65534));
        walk("constant CharLittle compareAndExchange", (b, i) -> (char) CHAR_LITTLE.compareAndExchange(b, i, 'x', (char) 65534));
        walk("constant CharLittle compareAndExchangeAcquire", (b, i) -> (char) CHAR_LITTLE.compareAndExchangeAcquire(b, i, 'x', (char) 65534));
        walk("constant CharLittle compareAndExchangeRelease", (b, i) -> (char) CHAR_LITTLE.compareAndExchangeRelease(b, i, 'x', (char) 65534));
        walk("constant CharLittle getAndSet", (b, i) -> (char) CHAR_LITTLE.getAndSet(b, i, 'x'));
        walk("constant CharLittle getAndSetAcquire", (b, i) -> (char) CHAR_LITTLE.getAndSetAcquire(b, i, 'x'));
        walk("constant CharLittle getAndSetRelease", (b, i) -> (char) CHAR_LITTLE.getAndSetRelease(b, i, 'x'));
        walk("constant CharLittle getAndAdd", (b, i) -> (char) CHAR_LITTLE.getAndAdd(b, i, 'x'));
        walk("constant CharLittle getAndAddAcquire", (b, i) -> (char) CHAR_LITTLE.getAndAddAcquire(b, i, 'x'));
        walk("constant CharLittle getAndAddRelease", (b, i) -> (char) CHAR_LITTLE.getAndAddRelease(b, i, 'x'));
        walk("constant CharLittle getAndBitwiseOr", (b, i) -> (char) CHAR_LITTLE.getAndBitwiseOr(b, i, 'x'));
        walk("constant CharLittle getAndBitwiseOrAcquire", (b, i) -> (char) CHAR_LITTLE.getAndBitwiseOrAcquire(b, i, 'x'));
        walk("constant CharLittle getAndBitwiseOrRelease", (b, i) -> (char) CHAR_LITTLE.getAndBitwiseOrRelease(b, i, 'x'));
        walk("constant CharLittle getAndBitwiseAnd", (b, i) -> (char) CHAR_LITTLE.getAndBitwiseAnd(b, i, 'x'));
        walk("constant CharLittle getAndBitwiseAndAcquire", (b, i) -> (char) CHAR_LITTLE.getAndBitwiseAndAcquire(b, i, 'x'));
        walk("constant CharLittle getAndBitwiseAndRelease", (b, i) -> (char) CHAR_LITTLE.getAndBitwiseAndRelease(b, i, 'x'));
        walk("constant CharLittle getAndBitwiseXor", (b, i) -> (char) CHAR_LITTLE.getAndBitwiseXor(b, i, 'x'));
        walk("constant CharLittle getAndBitwiseXorAcquire", (b, i) -> (char) CHAR_LITTLE.getAndBitwiseXorAcquire(b, i, 'x'));
        walk("constant CharLittle getAndBitwiseXorRelease", (b, i) -> (char) CHAR_LITTLE.getAndBitwiseXorRelease(b, i, 'x'));
    }

    private static void computedCharLittle(VarHandle h) {
        walk("computed CharLittle get", (b, i) -> (char) h.get(b, i));
        walk("computed CharLittle getVolatile", (b, i) -> (char) h.getVolatile(b, i));
        walk("computed CharLittle getAcquire", (b, i) -> (char) h.getAcquire(b, i));
        walk("computed CharLittle getOpaque", (b, i) -> (char) h.getOpaque(b, i));
        walk("computed CharLittle set", (b, i) -> { h.set(b, i, 'x'); return "set"; });
        walk("computed CharLittle setVolatile", (b, i) -> { h.setVolatile(b, i, 'x'); return "set"; });
        walk("computed CharLittle setRelease", (b, i) -> { h.setRelease(b, i, 'x'); return "set"; });
        walk("computed CharLittle setOpaque", (b, i) -> { h.setOpaque(b, i, 'x'); return "set"; });
        walk("computed CharLittle compareAndSet", (b, i) -> h.compareAndSet(b, i, 'x', (char) 65534));
        walk("computed CharLittle weakCompareAndSetPlain", (b, i) -> h.weakCompareAndSetPlain(b, i, 'x', (char) 65534));
        walk("computed CharLittle weakCompareAndSet", (b, i) -> h.weakCompareAndSet(b, i, 'x', (char) 65534));
        walk("computed CharLittle weakCompareAndSetAcquire", (b, i) -> h.weakCompareAndSetAcquire(b, i, 'x', (char) 65534));
        walk("computed CharLittle weakCompareAndSetRelease", (b, i) -> h.weakCompareAndSetRelease(b, i, 'x', (char) 65534));
        walk("computed CharLittle compareAndExchange", (b, i) -> (char) h.compareAndExchange(b, i, 'x', (char) 65534));
        walk("computed CharLittle compareAndExchangeAcquire", (b, i) -> (char) h.compareAndExchangeAcquire(b, i, 'x', (char) 65534));
        walk("computed CharLittle compareAndExchangeRelease", (b, i) -> (char) h.compareAndExchangeRelease(b, i, 'x', (char) 65534));
        walk("computed CharLittle getAndSet", (b, i) -> (char) h.getAndSet(b, i, 'x'));
        walk("computed CharLittle getAndSetAcquire", (b, i) -> (char) h.getAndSetAcquire(b, i, 'x'));
        walk("computed CharLittle getAndSetRelease", (b, i) -> (char) h.getAndSetRelease(b, i, 'x'));
        walk("computed CharLittle getAndAdd", (b, i) -> (char) h.getAndAdd(b, i, 'x'));
        walk("computed CharLittle getAndAddAcquire", (b, i) -> (char) h.getAndAddAcquire(b, i, 'x'));
        walk("computed CharLittle getAndAddRelease", (b, i) -> (char) h.getAndAddRelease(b, i, 'x'));
        walk("computed CharLittle getAndBitwiseOr", (b, i) -> (char) h.getAndBitwiseOr(b, i, 'x'));
        walk("computed CharLittle getAndBitwiseOrAcquire", (b, i) -> (char) h.getAndBitwiseOrAcquire(b, i, 'x'));
        walk("computed CharLittle getAndBitwiseOrRelease", (b, i) -> (char) h.getAndBitwiseOrRelease(b, i, 'x'));
        walk("computed CharLittle getAndBitwiseAnd", (b, i) -> (char) h.getAndBitwiseAnd(b, i, 'x'));
        walk("computed CharLittle getAndBitwiseAndAcquire", (b, i) -> (char) h.getAndBitwiseAndAcquire(b, i, 'x'));
        walk("computed CharLittle getAndBitwiseAndRelease", (b, i) -> (char) h.getAndBitwiseAndRelease(b, i, 'x'));
        walk("computed CharLittle getAndBitwiseXor", (b, i) -> (char) h.getAndBitwiseXor(b, i, 'x'));
        walk("computed CharLittle getAndBitwiseXorAcquire", (b, i) -> (char) h.getAndBitwiseXorAcquire(b, i, 'x'));
        walk("computed CharLittle getAndBitwiseXorRelease", (b, i) -> (char) h.getAndBitwiseXorRelease(b, i, 'x'));
    }

    private static void constantIntBig() {
        walk("constant IntBig get", (b, i) -> (int) INT_BIG.get(b, i));
        walk("constant IntBig getVolatile", (b, i) -> (int) INT_BIG.getVolatile(b, i));
        walk("constant IntBig getAcquire", (b, i) -> (int) INT_BIG.getAcquire(b, i));
        walk("constant IntBig getOpaque", (b, i) -> (int) INT_BIG.getOpaque(b, i));
        walk("constant IntBig set", (b, i) -> { INT_BIG.set(b, i, 0x01020304); return "set"; });
        walk("constant IntBig setVolatile", (b, i) -> { INT_BIG.setVolatile(b, i, 0x01020304); return "set"; });
        walk("constant IntBig setRelease", (b, i) -> { INT_BIG.setRelease(b, i, 0x01020304); return "set"; });
        walk("constant IntBig setOpaque", (b, i) -> { INT_BIG.setOpaque(b, i, 0x01020304); return "set"; });
        walk("constant IntBig compareAndSet", (b, i) -> INT_BIG.compareAndSet(b, i, (int) 0, 0x01020304) + " " + INT_BIG.compareAndSet(b, i, heldInt(b, i, INT_BIG), -2));
        walk("constant IntBig weakCompareAndSetPlain", (b, i) -> { while (!INT_BIG.weakCompareAndSetPlain(b, i, heldInt(b, i, INT_BIG), -2)) { } return "swapped"; });
        walk("constant IntBig weakCompareAndSet", (b, i) -> { while (!INT_BIG.weakCompareAndSet(b, i, heldInt(b, i, INT_BIG), -2)) { } return "swapped"; });
        walk("constant IntBig weakCompareAndSetAcquire", (b, i) -> { while (!INT_BIG.weakCompareAndSetAcquire(b, i, heldInt(b, i, INT_BIG), -2)) { } return "swapped"; });
        walk("constant IntBig weakCompareAndSetRelease", (b, i) -> { while (!INT_BIG.weakCompareAndSetRelease(b, i, heldInt(b, i, INT_BIG), -2)) { } return "swapped"; });
        walk("constant IntBig compareAndExchange", (b, i) -> (int) INT_BIG.compareAndExchange(b, i, (int) 0, 0x01020304) + " " + (int) INT_BIG.compareAndExchange(b, i, heldInt(b, i, INT_BIG), -2));
        walk("constant IntBig compareAndExchangeAcquire", (b, i) -> (int) INT_BIG.compareAndExchangeAcquire(b, i, (int) 0, 0x01020304) + " " + (int) INT_BIG.compareAndExchangeAcquire(b, i, heldInt(b, i, INT_BIG), -2));
        walk("constant IntBig compareAndExchangeRelease", (b, i) -> (int) INT_BIG.compareAndExchangeRelease(b, i, (int) 0, 0x01020304) + " " + (int) INT_BIG.compareAndExchangeRelease(b, i, heldInt(b, i, INT_BIG), -2));
        walk("constant IntBig getAndSet", (b, i) -> (int) INT_BIG.getAndSet(b, i, 0x01020304));
        walk("constant IntBig getAndSetAcquire", (b, i) -> (int) INT_BIG.getAndSetAcquire(b, i, 0x01020304));
        walk("constant IntBig getAndSetRelease", (b, i) -> (int) INT_BIG.getAndSetRelease(b, i, 0x01020304));
        walk("constant IntBig getAndAdd", (b, i) -> (int) INT_BIG.getAndAdd(b, i, 0x01020304));
        walk("constant IntBig getAndAddAcquire", (b, i) -> (int) INT_BIG.getAndAddAcquire(b, i, 0x01020304));
        walk("constant IntBig getAndAddRelease", (b, i) -> (int) INT_BIG.getAndAddRelease(b, i, 0x01020304));
        walk("constant IntBig getAndBitwiseOr", (b, i) -> (int) INT_BIG.getAndBitwiseOr(b, i, 0x01020304));
        walk("constant IntBig getAndBitwiseOrAcquire", (b, i) -> (int) INT_BIG.getAndBitwiseOrAcquire(b, i, 0x01020304));
        walk("constant IntBig getAndBitwiseOrRelease", (b, i) -> (int) INT_BIG.getAndBitwiseOrRelease(b, i, 0x01020304));
        walk("constant IntBig getAndBitwiseAnd", (b, i) -> (int) INT_BIG.getAndBitwiseAnd(b, i, 0x01020304));
        walk("constant IntBig getAndBitwiseAndAcquire", (b, i) -> (int) INT_BIG.getAndBitwiseAndAcquire(b, i, 0x01020304));
        walk("constant IntBig getAndBitwiseAndRelease", (b, i) -> (int) INT_BIG.getAndBitwiseAndRelease(b, i, 0x01020304));
        walk("constant IntBig getAndBitwiseXor", (b, i) -> (int) INT_BIG.getAndBitwiseXor(b, i, 0x01020304));
        walk("constant IntBig getAndBitwiseXorAcquire", (b, i) -> (int) INT_BIG.getAndBitwiseXorAcquire(b, i, 0x01020304));
        walk("constant IntBig getAndBitwiseXorRelease", (b, i) -> (int) INT_BIG.getAndBitwiseXorRelease(b, i, 0x01020304));
    }

    private static void computedIntBig(VarHandle h) {
        walk("computed IntBig get", (b, i) -> (int) h.get(b, i));
        walk("computed IntBig getVolatile", (b, i) -> (int) h.getVolatile(b, i));
        walk("computed IntBig getAcquire", (b, i) -> (int) h.getAcquire(b, i));
        walk("computed IntBig getOpaque", (b, i) -> (int) h.getOpaque(b, i));
        walk("computed IntBig set", (b, i) -> { h.set(b, i, 0x01020304); return "set"; });
        walk("computed IntBig setVolatile", (b, i) -> { h.setVolatile(b, i, 0x01020304); return "set"; });
        walk("computed IntBig setRelease", (b, i) -> { h.setRelease(b, i, 0x01020304); return "set"; });
        walk("computed IntBig setOpaque", (b, i) -> { h.setOpaque(b, i, 0x01020304); return "set"; });
        walk("computed IntBig compareAndSet", (b, i) -> h.compareAndSet(b, i, (int) 0, 0x01020304) + " " + h.compareAndSet(b, i, heldInt(b, i, h), -2));
        walk("computed IntBig weakCompareAndSetPlain", (b, i) -> { while (!h.weakCompareAndSetPlain(b, i, heldInt(b, i, h), -2)) { } return "swapped"; });
        walk("computed IntBig weakCompareAndSet", (b, i) -> { while (!h.weakCompareAndSet(b, i, heldInt(b, i, h), -2)) { } return "swapped"; });
        walk("computed IntBig weakCompareAndSetAcquire", (b, i) -> { while (!h.weakCompareAndSetAcquire(b, i, heldInt(b, i, h), -2)) { } return "swapped"; });
        walk("computed IntBig weakCompareAndSetRelease", (b, i) -> { while (!h.weakCompareAndSetRelease(b, i, heldInt(b, i, h), -2)) { } return "swapped"; });
        walk("computed IntBig compareAndExchange", (b, i) -> (int) h.compareAndExchange(b, i, (int) 0, 0x01020304) + " " + (int) h.compareAndExchange(b, i, heldInt(b, i, h), -2));
        walk("computed IntBig compareAndExchangeAcquire", (b, i) -> (int) h.compareAndExchangeAcquire(b, i, (int) 0, 0x01020304) + " " + (int) h.compareAndExchangeAcquire(b, i, heldInt(b, i, h), -2));
        walk("computed IntBig compareAndExchangeRelease", (b, i) -> (int) h.compareAndExchangeRelease(b, i, (int) 0, 0x01020304) + " " + (int) h.compareAndExchangeRelease(b, i, heldInt(b, i, h), -2));
        walk("computed IntBig getAndSet", (b, i) -> (int) h.getAndSet(b, i, 0x01020304));
        walk("computed IntBig getAndSetAcquire", (b, i) -> (int) h.getAndSetAcquire(b, i, 0x01020304));
        walk("computed IntBig getAndSetRelease", (b, i) -> (int) h.getAndSetRelease(b, i, 0x01020304));
        walk("computed IntBig getAndAdd", (b, i) -> (int) h.getAndAdd(b, i, 0x01020304));
        walk("computed IntBig getAndAddAcquire", (b, i) -> (int) h.getAndAddAcquire(b, i, 0x01020304));
        walk("computed IntBig getAndAddRelease", (b, i) -> (int) h.getAndAddRelease(b, i, 0x01020304));
        walk("computed IntBig getAndBitwiseOr", (b, i) -> (int) h.getAndBitwiseOr(b, i, 0x01020304));
        walk("computed IntBig getAndBitwiseOrAcquire", (b, i) -> (int) h.getAndBitwiseOrAcquire(b, i, 0x01020304));
        walk("computed IntBig getAndBitwiseOrRelease", (b, i) -> (int) h.getAndBitwiseOrRelease(b, i, 0x01020304));
        walk("computed IntBig getAndBitwiseAnd", (b, i) -> (int) h.getAndBitwiseAnd(b, i, 0x01020304));
        walk("computed IntBig getAndBitwiseAndAcquire", (b, i) -> (int) h.getAndBitwiseAndAcquire(b, i, 0x01020304));
        walk("computed IntBig getAndBitwiseAndRelease", (b, i) -> (int) h.getAndBitwiseAndRelease(b, i, 0x01020304));
        walk("computed IntBig getAndBitwiseXor", (b, i) -> (int) h.getAndBitwiseXor(b, i, 0x01020304));
        walk("computed IntBig getAndBitwiseXorAcquire", (b, i) -> (int) h.getAndBitwiseXorAcquire(b, i, 0x01020304));
        walk("computed IntBig getAndBitwiseXorRelease", (b, i) -> (int) h.getAndBitwiseXorRelease(b, i, 0x01020304));
    }

    private static void constantIntLittle() {
        walk("constant IntLittle get", (b, i) -> (int) INT_LITTLE.get(b, i));
        walk("constant IntLittle getVolatile", (b, i) -> (int) INT_LITTLE.getVolatile(b, i));
        walk("constant IntLittle getAcquire", (b, i) -> (int) INT_LITTLE.getAcquire(b, i));
        walk("constant IntLittle getOpaque", (b, i) -> (int) INT_LITTLE.getOpaque(b, i));
        walk("constant IntLittle set", (b, i) -> { INT_LITTLE.set(b, i, 0x01020304); return "set"; });
        walk("constant IntLittle setVolatile", (b, i) -> { INT_LITTLE.setVolatile(b, i, 0x01020304); return "set"; });
        walk("constant IntLittle setRelease", (b, i) -> { INT_LITTLE.setRelease(b, i, 0x01020304); return "set"; });
        walk("constant IntLittle setOpaque", (b, i) -> { INT_LITTLE.setOpaque(b, i, 0x01020304); return "set"; });
        walk("constant IntLittle compareAndSet", (b, i) -> INT_LITTLE.compareAndSet(b, i, (int) 0, 0x01020304) + " " + INT_LITTLE.compareAndSet(b, i, heldInt(b, i, INT_LITTLE), -2));
        walk("constant IntLittle weakCompareAndSetPlain", (b, i) -> { while (!INT_LITTLE.weakCompareAndSetPlain(b, i, heldInt(b, i, INT_LITTLE), -2)) { } return "swapped"; });
        walk("constant IntLittle weakCompareAndSet", (b, i) -> { while (!INT_LITTLE.weakCompareAndSet(b, i, heldInt(b, i, INT_LITTLE), -2)) { } return "swapped"; });
        walk("constant IntLittle weakCompareAndSetAcquire", (b, i) -> { while (!INT_LITTLE.weakCompareAndSetAcquire(b, i, heldInt(b, i, INT_LITTLE), -2)) { } return "swapped"; });
        walk("constant IntLittle weakCompareAndSetRelease", (b, i) -> { while (!INT_LITTLE.weakCompareAndSetRelease(b, i, heldInt(b, i, INT_LITTLE), -2)) { } return "swapped"; });
        walk("constant IntLittle compareAndExchange", (b, i) -> (int) INT_LITTLE.compareAndExchange(b, i, (int) 0, 0x01020304) + " " + (int) INT_LITTLE.compareAndExchange(b, i, heldInt(b, i, INT_LITTLE), -2));
        walk("constant IntLittle compareAndExchangeAcquire", (b, i) -> (int) INT_LITTLE.compareAndExchangeAcquire(b, i, (int) 0, 0x01020304) + " " + (int) INT_LITTLE.compareAndExchangeAcquire(b, i, heldInt(b, i, INT_LITTLE), -2));
        walk("constant IntLittle compareAndExchangeRelease", (b, i) -> (int) INT_LITTLE.compareAndExchangeRelease(b, i, (int) 0, 0x01020304) + " " + (int) INT_LITTLE.compareAndExchangeRelease(b, i, heldInt(b, i, INT_LITTLE), -2));
        walk("constant IntLittle getAndSet", (b, i) -> (int) INT_LITTLE.getAndSet(b, i, 0x01020304));
        walk("constant IntLittle getAndSetAcquire", (b, i) -> (int) INT_LITTLE.getAndSetAcquire(b, i, 0x01020304));
        walk("constant IntLittle getAndSetRelease", (b, i) -> (int) INT_LITTLE.getAndSetRelease(b, i, 0x01020304));
        walk("constant IntLittle getAndAdd", (b, i) -> (int) INT_LITTLE.getAndAdd(b, i, 0x01020304));
        walk("constant IntLittle getAndAddAcquire", (b, i) -> (int) INT_LITTLE.getAndAddAcquire(b, i, 0x01020304));
        walk("constant IntLittle getAndAddRelease", (b, i) -> (int) INT_LITTLE.getAndAddRelease(b, i, 0x01020304));
        walk("constant IntLittle getAndBitwiseOr", (b, i) -> (int) INT_LITTLE.getAndBitwiseOr(b, i, 0x01020304));
        walk("constant IntLittle getAndBitwiseOrAcquire", (b, i) -> (int) INT_LITTLE.getAndBitwiseOrAcquire(b, i, 0x01020304));
        walk("constant IntLittle getAndBitwiseOrRelease", (b, i) -> (int) INT_LITTLE.getAndBitwiseOrRelease(b, i, 0x01020304));
        walk("constant IntLittle getAndBitwiseAnd", (b, i) -> (int) INT_LITTLE.getAndBitwiseAnd(b, i, 0x01020304));
        walk("constant IntLittle getAndBitwiseAndAcquire", (b, i) -> (int) INT_LITTLE.getAndBitwiseAndAcquire(b, i, 0x01020304));
        walk("constant IntLittle getAndBitwiseAndRelease", (b, i) -> (int) INT_LITTLE.getAndBitwiseAndRelease(b, i, 0x01020304));
        walk("constant IntLittle getAndBitwiseXor", (b, i) -> (int) INT_LITTLE.getAndBitwiseXor(b, i, 0x01020304));
        walk("constant IntLittle getAndBitwiseXorAcquire", (b, i) -> (int) INT_LITTLE.getAndBitwiseXorAcquire(b, i, 0x01020304));
        walk("constant IntLittle getAndBitwiseXorRelease", (b, i) -> (int) INT_LITTLE.getAndBitwiseXorRelease(b, i, 0x01020304));
    }

    private static void computedIntLittle(VarHandle h) {
        walk("computed IntLittle get", (b, i) -> (int) h.get(b, i));
        walk("computed IntLittle getVolatile", (b, i) -> (int) h.getVolatile(b, i));
        walk("computed IntLittle getAcquire", (b, i) -> (int) h.getAcquire(b, i));
        walk("computed IntLittle getOpaque", (b, i) -> (int) h.getOpaque(b, i));
        walk("computed IntLittle set", (b, i) -> { h.set(b, i, 0x01020304); return "set"; });
        walk("computed IntLittle setVolatile", (b, i) -> { h.setVolatile(b, i, 0x01020304); return "set"; });
        walk("computed IntLittle setRelease", (b, i) -> { h.setRelease(b, i, 0x01020304); return "set"; });
        walk("computed IntLittle setOpaque", (b, i) -> { h.setOpaque(b, i, 0x01020304); return "set"; });
        walk("computed IntLittle compareAndSet", (b, i) -> h.compareAndSet(b, i, (int) 0, 0x01020304) + " " + h.compareAndSet(b, i, heldInt(b, i, h), -2));
        walk("computed IntLittle weakCompareAndSetPlain", (b, i) -> { while (!h.weakCompareAndSetPlain(b, i, heldInt(b, i, h), -2)) { } return "swapped"; });
        walk("computed IntLittle weakCompareAndSet", (b, i) -> { while (!h.weakCompareAndSet(b, i, heldInt(b, i, h), -2)) { } return "swapped"; });
        walk("computed IntLittle weakCompareAndSetAcquire", (b, i) -> { while (!h.weakCompareAndSetAcquire(b, i, heldInt(b, i, h), -2)) { } return "swapped"; });
        walk("computed IntLittle weakCompareAndSetRelease", (b, i) -> { while (!h.weakCompareAndSetRelease(b, i, heldInt(b, i, h), -2)) { } return "swapped"; });
        walk("computed IntLittle compareAndExchange", (b, i) -> (int) h.compareAndExchange(b, i, (int) 0, 0x01020304) + " " + (int) h.compareAndExchange(b, i, heldInt(b, i, h), -2));
        walk("computed IntLittle compareAndExchangeAcquire", (b, i) -> (int) h.compareAndExchangeAcquire(b, i, (int) 0, 0x01020304) + " " + (int) h.compareAndExchangeAcquire(b, i, heldInt(b, i, h), -2));
        walk("computed IntLittle compareAndExchangeRelease", (b, i) -> (int) h.compareAndExchangeRelease(b, i, (int) 0, 0x01020304) + " " + (int) h.compareAndExchangeRelease(b, i, heldInt(b, i, h), -2));
        walk("computed IntLittle getAndSet", (b, i) -> (int) h.getAndSet(b, i, 0x01020304));
        walk("computed IntLittle getAndSetAcquire", (b, i) -> (int) h.getAndSetAcquire(b, i, 0x01020304));
        walk("computed IntLittle getAndSetRelease", (b, i) -> (int) h.getAndSetRelease(b, i, 0x01020304));
        walk("computed IntLittle getAndAdd", (b, i) -> (int) h.getAndAdd(b, i, 0x01020304));
        walk("computed IntLittle getAndAddAcquire", (b, i) -> (int) h.getAndAddAcquire(b, i, 0x01020304));
        walk("computed IntLittle getAndAddRelease", (b, i) -> (int) h.getAndAddRelease(b, i, 0x01020304));
        walk("computed IntLittle getAndBitwiseOr", (b, i) -> (int) h.getAndBitwiseOr(b, i, 0x01020304));
        walk("computed IntLittle getAndBitwiseOrAcquire", (b, i) -> (int) h.getAndBitwiseOrAcquire(b, i, 0x01020304));
        walk("computed IntLittle getAndBitwiseOrRelease", (b, i) -> (int) h.getAndBitwiseOrRelease(b, i, 0x01020304));
        walk("computed IntLittle getAndBitwiseAnd", (b, i) -> (int) h.getAndBitwiseAnd(b, i, 0x01020304));
        walk("computed IntLittle getAndBitwiseAndAcquire", (b, i) -> (int) h.getAndBitwiseAndAcquire(b, i, 0x01020304));
        walk("computed IntLittle getAndBitwiseAndRelease", (b, i) -> (int) h.getAndBitwiseAndRelease(b, i, 0x01020304));
        walk("computed IntLittle getAndBitwiseXor", (b, i) -> (int) h.getAndBitwiseXor(b, i, 0x01020304));
        walk("computed IntLittle getAndBitwiseXorAcquire", (b, i) -> (int) h.getAndBitwiseXorAcquire(b, i, 0x01020304));
        walk("computed IntLittle getAndBitwiseXorRelease", (b, i) -> (int) h.getAndBitwiseXorRelease(b, i, 0x01020304));
    }

    private static void constantLongBig() {
        walk("constant LongBig get", (b, i) -> (long) LONG_BIG.get(b, i));
        walk("constant LongBig getVolatile", (b, i) -> (long) LONG_BIG.getVolatile(b, i));
        walk("constant LongBig getAcquire", (b, i) -> (long) LONG_BIG.getAcquire(b, i));
        walk("constant LongBig getOpaque", (b, i) -> (long) LONG_BIG.getOpaque(b, i));
        walk("constant LongBig set", (b, i) -> { LONG_BIG.set(b, i, 0x0102030405060708L); return "set"; });
        walk("constant LongBig setVolatile", (b, i) -> { LONG_BIG.setVolatile(b, i, 0x0102030405060708L); return "set"; });
        walk("constant LongBig setRelease", (b, i) -> { LONG_BIG.setRelease(b, i, 0x0102030405060708L); return "set"; });
        walk("constant LongBig setOpaque", (b, i) -> { LONG_BIG.setOpaque(b, i, 0x0102030405060708L); return "set"; });
        walk("constant LongBig compareAndSet", (b, i) -> LONG_BIG.compareAndSet(b, i, (long) 0, 0x0102030405060708L) + " " + LONG_BIG.compareAndSet(b, i, heldLong(b, i, LONG_BIG), -2L));
        walk("constant LongBig weakCompareAndSetPlain", (b, i) -> { while (!LONG_BIG.weakCompareAndSetPlain(b, i, heldLong(b, i, LONG_BIG), -2L)) { } return "swapped"; });
        walk("constant LongBig weakCompareAndSet", (b, i) -> { while (!LONG_BIG.weakCompareAndSet(b, i, heldLong(b, i, LONG_BIG), -2L)) { } return "swapped"; });
        walk("constant LongBig weakCompareAndSetAcquire", (b, i) -> { while (!LONG_BIG.weakCompareAndSetAcquire(b, i, heldLong(b, i, LONG_BIG), -2L)) { } return "swapped"; });
        walk("constant LongBig weakCompareAndSetRelease", (b, i) -> { while (!LONG_BIG.weakCompareAndSetRelease(b, i, heldLong(b, i, LONG_BIG), -2L)) { } return "swapped"; });
        walk("constant LongBig compareAndExchange", (b, i) -> (long) LONG_BIG.compareAndExchange(b, i, (long) 0, 0x0102030405060708L) + " " + (long) LONG_BIG.compareAndExchange(b, i, heldLong(b, i, LONG_BIG), -2L));
        walk("constant LongBig compareAndExchangeAcquire", (b, i) -> (long) LONG_BIG.compareAndExchangeAcquire(b, i, (long) 0, 0x0102030405060708L) + " " + (long) LONG_BIG.compareAndExchangeAcquire(b, i, heldLong(b, i, LONG_BIG), -2L));
        walk("constant LongBig compareAndExchangeRelease", (b, i) -> (long) LONG_BIG.compareAndExchangeRelease(b, i, (long) 0, 0x0102030405060708L) + " " + (long) LONG_BIG.compareAndExchangeRelease(b, i, heldLong(b, i, LONG_BIG), -2L));
        walk("constant LongBig getAndSet", (b, i) -> (long) LONG_BIG.getAndSet(b, i, 0x0102030405060708L));
        walk("constant LongBig getAndSetAcquire", (b, i) -> (long) LONG_BIG.getAndSetAcquire(b, i, 0x0102030405060708L));
        walk("constant LongBig getAndSetRelease", (b, i) -> (long) LONG_BIG.getAndSetRelease(b, i, 0x0102030405060708L));
        walk("constant LongBig getAndAdd", (b, i) -> (long) LONG_BIG.getAndAdd(b, i, 0x0102030405060708L));
        walk("constant LongBig getAndAddAcquire", (b, i) -> (long) LONG_BIG.getAndAddAcquire(b, i, 0x0102030405060708L));
        walk("constant LongBig getAndAddRelease", (b, i) -> (long) LONG_BIG.getAndAddRelease(b, i, 0x0102030405060708L));
        walk("constant LongBig getAndBitwiseOr", (b, i) -> (long) LONG_BIG.getAndBitwiseOr(b, i, 0x0102030405060708L));
        walk("constant LongBig getAndBitwiseOrAcquire", (b, i) -> (long) LONG_BIG.getAndBitwiseOrAcquire(b, i, 0x0102030405060708L));
        walk("constant LongBig getAndBitwiseOrRelease", (b, i) -> (long) LONG_BIG.getAndBitwiseOrRelease(b, i, 0x0102030405060708L));
        walk("constant LongBig getAndBitwiseAnd", (b, i) -> (long) LONG_BIG.getAndBitwiseAnd(b, i, 0x0102030405060708L));
        walk("constant LongBig getAndBitwiseAndAcquire", (b, i) -> (long) LONG_BIG.getAndBitwiseAndAcquire(b, i, 0x0102030405060708L));
        walk("constant LongBig getAndBitwiseAndRelease", (b, i) -> (long) LONG_BIG.getAndBitwiseAndRelease(b, i, 0x0102030405060708L));
        walk("constant LongBig getAndBitwiseXor", (b, i) -> (long) LONG_BIG.getAndBitwiseXor(b, i, 0x0102030405060708L));
        walk("constant LongBig getAndBitwiseXorAcquire", (b, i) -> (long) LONG_BIG.getAndBitwiseXorAcquire(b, i, 0x0102030405060708L));
        walk("constant LongBig getAndBitwiseXorRelease", (b, i) -> (long) LONG_BIG.getAndBitwiseXorRelease(b, i, 0x0102030405060708L));
    }

    private static void computedLongBig(VarHandle h) {
        walk("computed LongBig get", (b, i) -> (long) h.get(b, i));
        walk("computed LongBig getVolatile", (b, i) -> (long) h.getVolatile(b, i));
        walk("computed LongBig getAcquire", (b, i) -> (long) h.getAcquire(b, i));
        walk("computed LongBig getOpaque", (b, i) -> (long) h.getOpaque(b, i));
        walk("computed LongBig set", (b, i) -> { h.set(b, i, 0x0102030405060708L); return "set"; });
        walk("computed LongBig setVolatile", (b, i) -> { h.setVolatile(b, i, 0x0102030405060708L); return "set"; });
        walk("computed LongBig setRelease", (b, i) -> { h.setRelease(b, i, 0x0102030405060708L); return "set"; });
        walk("computed LongBig setOpaque", (b, i) -> { h.setOpaque(b, i, 0x0102030405060708L); return "set"; });
        walk("computed LongBig compareAndSet", (b, i) -> h.compareAndSet(b, i, (long) 0, 0x0102030405060708L) + " " + h.compareAndSet(b, i, heldLong(b, i, h), -2L));
        walk("computed LongBig weakCompareAndSetPlain", (b, i) -> { while (!h.weakCompareAndSetPlain(b, i, heldLong(b, i, h), -2L)) { } return "swapped"; });
        walk("computed LongBig weakCompareAndSet", (b, i) -> { while (!h.weakCompareAndSet(b, i, heldLong(b, i, h), -2L)) { } return "swapped"; });
        walk("computed LongBig weakCompareAndSetAcquire", (b, i) -> { while (!h.weakCompareAndSetAcquire(b, i, heldLong(b, i, h), -2L)) { } return "swapped"; });
        walk("computed LongBig weakCompareAndSetRelease", (b, i) -> { while (!h.weakCompareAndSetRelease(b, i, heldLong(b, i, h), -2L)) { } return "swapped"; });
        walk("computed LongBig compareAndExchange", (b, i) -> (long) h.compareAndExchange(b, i, (long) 0, 0x0102030405060708L) + " " + (long) h.compareAndExchange(b, i, heldLong(b, i, h), -2L));
        walk("computed LongBig compareAndExchangeAcquire", (b, i) -> (long) h.compareAndExchangeAcquire(b, i, (long) 0, 0x0102030405060708L) + " " + (long) h.compareAndExchangeAcquire(b, i, heldLong(b, i, h), -2L));
        walk("computed LongBig compareAndExchangeRelease", (b, i) -> (long) h.compareAndExchangeRelease(b, i, (long) 0, 0x0102030405060708L) + " " + (long) h.compareAndExchangeRelease(b, i, heldLong(b, i, h), -2L));
        walk("computed LongBig getAndSet", (b, i) -> (long) h.getAndSet(b, i, 0x0102030405060708L));
        walk("computed LongBig getAndSetAcquire", (b, i) -> (long) h.getAndSetAcquire(b, i, 0x0102030405060708L));
        walk("computed LongBig getAndSetRelease", (b, i) -> (long) h.getAndSetRelease(b, i, 0x0102030405060708L));
        walk("computed LongBig getAndAdd", (b, i) -> (long) h.getAndAdd(b, i, 0x0102030405060708L));
        walk("computed LongBig getAndAddAcquire", (b, i) -> (long) h.getAndAddAcquire(b, i, 0x0102030405060708L));
        walk("computed LongBig getAndAddRelease", (b, i) -> (long) h.getAndAddRelease(b, i, 0x0102030405060708L));
        walk("computed LongBig getAndBitwiseOr", (b, i) -> (long) h.getAndBitwiseOr(b, i, 0x0102030405060708L));
        walk("computed LongBig getAndBitwiseOrAcquire", (b, i) -> (long) h.getAndBitwiseOrAcquire(b, i, 0x0102030405060708L));
        walk("computed LongBig getAndBitwiseOrRelease", (b, i) -> (long) h.getAndBitwiseOrRelease(b, i, 0x0102030405060708L));
        walk("computed LongBig getAndBitwiseAnd", (b, i) -> (long) h.getAndBitwiseAnd(b, i, 0x0102030405060708L));
        walk("computed LongBig getAndBitwiseAndAcquire", (b, i) -> (long) h.getAndBitwiseAndAcquire(b, i, 0x0102030405060708L));
        walk("computed LongBig getAndBitwiseAndRelease", (b, i) -> (long) h.getAndBitwiseAndRelease(b, i, 0x0102030405060708L));
        walk("computed LongBig getAndBitwiseXor", (b, i) -> (long) h.getAndBitwiseXor(b, i, 0x0102030405060708L));
        walk("computed LongBig getAndBitwiseXorAcquire", (b, i) -> (long) h.getAndBitwiseXorAcquire(b, i, 0x0102030405060708L));
        walk("computed LongBig getAndBitwiseXorRelease", (b, i) -> (long) h.getAndBitwiseXorRelease(b, i, 0x0102030405060708L));
    }

    private static void constantLongLittle() {
        walk("constant LongLittle get", (b, i) -> (long) LONG_LITTLE.get(b, i));
        walk("constant LongLittle getVolatile", (b, i) -> (long) LONG_LITTLE.getVolatile(b, i));
        walk("constant LongLittle getAcquire", (b, i) -> (long) LONG_LITTLE.getAcquire(b, i));
        walk("constant LongLittle getOpaque", (b, i) -> (long) LONG_LITTLE.getOpaque(b, i));
        walk("constant LongLittle set", (b, i) -> { LONG_LITTLE.set(b, i, 0x0102030405060708L); return "set"; });
        walk("constant LongLittle setVolatile", (b, i) -> { LONG_LITTLE.setVolatile(b, i, 0x0102030405060708L); return "set"; });
        walk("constant LongLittle setRelease", (b, i) -> { LONG_LITTLE.setRelease(b, i, 0x0102030405060708L); return "set"; });
        walk("constant LongLittle setOpaque", (b, i) -> { LONG_LITTLE.setOpaque(b, i, 0x0102030405060708L); return "set"; });
        walk("constant LongLittle compareAndSet", (b, i) -> LONG_LITTLE.compareAndSet(b, i, (long) 0, 0x0102030405060708L) + " " + LONG_LITTLE.compareAndSet(b, i, heldLong(b, i, LONG_LITTLE), -2L));
        walk("constant LongLittle weakCompareAndSetPlain", (b, i) -> { while (!LONG_LITTLE.weakCompareAndSetPlain(b, i, heldLong(b, i, LONG_LITTLE), -2L)) { } return "swapped"; });
        walk("constant LongLittle weakCompareAndSet", (b, i) -> { while (!LONG_LITTLE.weakCompareAndSet(b, i, heldLong(b, i, LONG_LITTLE), -2L)) { } return "swapped"; });
        walk("constant LongLittle weakCompareAndSetAcquire", (b, i) -> { while (!LONG_LITTLE.weakCompareAndSetAcquire(b, i, heldLong(b, i, LONG_LITTLE), -2L)) { } return "swapped"; });
        walk("constant LongLittle weakCompareAndSetRelease", (b, i) -> { while (!LONG_LITTLE.weakCompareAndSetRelease(b, i, heldLong(b, i, LONG_LITTLE), -2L)) { } return "swapped"; });
        walk("constant LongLittle compareAndExchange", (b, i) -> (long) LONG_LITTLE.compareAndExchange(b, i, (long) 0, 0x0102030405060708L) + " " + (long) LONG_LITTLE.compareAndExchange(b, i, heldLong(b, i, LONG_LITTLE), -2L));
        walk("constant LongLittle compareAndExchangeAcquire", (b, i) -> (long) LONG_LITTLE.compareAndExchangeAcquire(b, i, (long) 0, 0x0102030405060708L) + " " + (long) LONG_LITTLE.compareAndExchangeAcquire(b, i, heldLong(b, i, LONG_LITTLE), -2L));
        walk("constant LongLittle compareAndExchangeRelease", (b, i) -> (long) LONG_LITTLE.compareAndExchangeRelease(b, i, (long) 0, 0x0102030405060708L) + " " + (long) LONG_LITTLE.compareAndExchangeRelease(b, i, heldLong(b, i, LONG_LITTLE), -2L));
        walk("constant LongLittle getAndSet", (b, i) -> (long) LONG_LITTLE.getAndSet(b, i, 0x0102030405060708L));
        walk("constant LongLittle getAndSetAcquire", (b, i) -> (long) LONG_LITTLE.getAndSetAcquire(b, i, 0x0102030405060708L));
        walk("constant LongLittle getAndSetRelease", (b, i) -> (long) LONG_LITTLE.getAndSetRelease(b, i, 0x0102030405060708L));
        walk("constant LongLittle getAndAdd", (b, i) -> (long) LONG_LITTLE.getAndAdd(b, i, 0x0102030405060708L));
        walk("constant LongLittle getAndAddAcquire", (b, i) -> (long) LONG_LITTLE.getAndAddAcquire(b, i, 0x0102030405060708L));
        walk("constant LongLittle getAndAddRelease", (b, i) -> (long) LONG_LITTLE.getAndAddRelease(b, i, 0x0102030405060708L));
        walk("constant LongLittle getAndBitwiseOr", (b, i) -> (long) LONG_LITTLE.getAndBitwiseOr(b, i, 0x0102030405060708L));
        walk("constant LongLittle getAndBitwiseOrAcquire", (b, i) -> (long) LONG_LITTLE.getAndBitwiseOrAcquire(b, i, 0x0102030405060708L));
        walk("constant LongLittle getAndBitwiseOrRelease", (b, i) -> (long) LONG_LITTLE.getAndBitwiseOrRelease(b, i, 0x0102030405060708L));
        walk("constant LongLittle getAndBitwiseAnd", (b, i) -> (long) LONG_LITTLE.getAndBitwiseAnd(b, i, 0x0102030405060708L));
        walk("constant LongLittle getAndBitwiseAndAcquire", (b, i) -> (long) LONG_LITTLE.getAndBitwiseAndAcquire(b, i, 0x0102030405060708L));
        walk("constant LongLittle getAndBitwiseAndRelease", (b, i) -> (long) LONG_LITTLE.getAndBitwiseAndRelease(b, i, 0x0102030405060708L));
        walk("constant LongLittle getAndBitwiseXor", (b, i) -> (long) LONG_LITTLE.getAndBitwiseXor(b, i, 0x0102030405060708L));
        walk("constant LongLittle getAndBitwiseXorAcquire", (b, i) -> (long) LONG_LITTLE.getAndBitwiseXorAcquire(b, i, 0x0102030405060708L));
        walk("constant LongLittle getAndBitwiseXorRelease", (b, i) -> (long) LONG_LITTLE.getAndBitwiseXorRelease(b, i, 0x0102030405060708L));
    }

    private static void computedLongLittle(VarHandle h) {
        walk("computed LongLittle get", (b, i) -> (long) h.get(b, i));
        walk("computed LongLittle getVolatile", (b, i) -> (long) h.getVolatile(b, i));
        walk("computed LongLittle getAcquire", (b, i) -> (long) h.getAcquire(b, i));
        walk("computed LongLittle getOpaque", (b, i) -> (long) h.getOpaque(b, i));
        walk("computed LongLittle set", (b, i) -> { h.set(b, i, 0x0102030405060708L); return "set"; });
        walk("computed LongLittle setVolatile", (b, i) -> { h.setVolatile(b, i, 0x0102030405060708L); return "set"; });
        walk("computed LongLittle setRelease", (b, i) -> { h.setRelease(b, i, 0x0102030405060708L); return "set"; });
        walk("computed LongLittle setOpaque", (b, i) -> { h.setOpaque(b, i, 0x0102030405060708L); return "set"; });
        walk("computed LongLittle compareAndSet", (b, i) -> h.compareAndSet(b, i, (long) 0, 0x0102030405060708L) + " " + h.compareAndSet(b, i, heldLong(b, i, h), -2L));
        walk("computed LongLittle weakCompareAndSetPlain", (b, i) -> { while (!h.weakCompareAndSetPlain(b, i, heldLong(b, i, h), -2L)) { } return "swapped"; });
        walk("computed LongLittle weakCompareAndSet", (b, i) -> { while (!h.weakCompareAndSet(b, i, heldLong(b, i, h), -2L)) { } return "swapped"; });
        walk("computed LongLittle weakCompareAndSetAcquire", (b, i) -> { while (!h.weakCompareAndSetAcquire(b, i, heldLong(b, i, h), -2L)) { } return "swapped"; });
        walk("computed LongLittle weakCompareAndSetRelease", (b, i) -> { while (!h.weakCompareAndSetRelease(b, i, heldLong(b, i, h), -2L)) { } return "swapped"; });
        walk("computed LongLittle compareAndExchange", (b, i) -> (long) h.compareAndExchange(b, i, (long) 0, 0x0102030405060708L) + " " + (long) h.compareAndExchange(b, i, heldLong(b, i, h), -2L));
        walk("computed LongLittle compareAndExchangeAcquire", (b, i) -> (long) h.compareAndExchangeAcquire(b, i, (long) 0, 0x0102030405060708L) + " " + (long) h.compareAndExchangeAcquire(b, i, heldLong(b, i, h), -2L));
        walk("computed LongLittle compareAndExchangeRelease", (b, i) -> (long) h.compareAndExchangeRelease(b, i, (long) 0, 0x0102030405060708L) + " " + (long) h.compareAndExchangeRelease(b, i, heldLong(b, i, h), -2L));
        walk("computed LongLittle getAndSet", (b, i) -> (long) h.getAndSet(b, i, 0x0102030405060708L));
        walk("computed LongLittle getAndSetAcquire", (b, i) -> (long) h.getAndSetAcquire(b, i, 0x0102030405060708L));
        walk("computed LongLittle getAndSetRelease", (b, i) -> (long) h.getAndSetRelease(b, i, 0x0102030405060708L));
        walk("computed LongLittle getAndAdd", (b, i) -> (long) h.getAndAdd(b, i, 0x0102030405060708L));
        walk("computed LongLittle getAndAddAcquire", (b, i) -> (long) h.getAndAddAcquire(b, i, 0x0102030405060708L));
        walk("computed LongLittle getAndAddRelease", (b, i) -> (long) h.getAndAddRelease(b, i, 0x0102030405060708L));
        walk("computed LongLittle getAndBitwiseOr", (b, i) -> (long) h.getAndBitwiseOr(b, i, 0x0102030405060708L));
        walk("computed LongLittle getAndBitwiseOrAcquire", (b, i) -> (long) h.getAndBitwiseOrAcquire(b, i, 0x0102030405060708L));
        walk("computed LongLittle getAndBitwiseOrRelease", (b, i) -> (long) h.getAndBitwiseOrRelease(b, i, 0x0102030405060708L));
        walk("computed LongLittle getAndBitwiseAnd", (b, i) -> (long) h.getAndBitwiseAnd(b, i, 0x0102030405060708L));
        walk("computed LongLittle getAndBitwiseAndAcquire", (b, i) -> (long) h.getAndBitwiseAndAcquire(b, i, 0x0102030405060708L));
        walk("computed LongLittle getAndBitwiseAndRelease", (b, i) -> (long) h.getAndBitwiseAndRelease(b, i, 0x0102030405060708L));
        walk("computed LongLittle getAndBitwiseXor", (b, i) -> (long) h.getAndBitwiseXor(b, i, 0x0102030405060708L));
        walk("computed LongLittle getAndBitwiseXorAcquire", (b, i) -> (long) h.getAndBitwiseXorAcquire(b, i, 0x0102030405060708L));
        walk("computed LongLittle getAndBitwiseXorRelease", (b, i) -> (long) h.getAndBitwiseXorRelease(b, i, 0x0102030405060708L));
    }

    private static void constantFloatBig() {
        walk("constant FloatBig get", (b, i) -> (float) FLOAT_BIG.get(b, i));
        walk("constant FloatBig getVolatile", (b, i) -> (float) FLOAT_BIG.getVolatile(b, i));
        walk("constant FloatBig getAcquire", (b, i) -> (float) FLOAT_BIG.getAcquire(b, i));
        walk("constant FloatBig getOpaque", (b, i) -> (float) FLOAT_BIG.getOpaque(b, i));
        walk("constant FloatBig set", (b, i) -> { FLOAT_BIG.set(b, i, -0.0f); return "set"; });
        walk("constant FloatBig setVolatile", (b, i) -> { FLOAT_BIG.setVolatile(b, i, -0.0f); return "set"; });
        walk("constant FloatBig setRelease", (b, i) -> { FLOAT_BIG.setRelease(b, i, -0.0f); return "set"; });
        walk("constant FloatBig setOpaque", (b, i) -> { FLOAT_BIG.setOpaque(b, i, -0.0f); return "set"; });
        walk("constant FloatBig compareAndSet", (b, i) -> FLOAT_BIG.compareAndSet(b, i, (float) 0, -0.0f) + " " + FLOAT_BIG.compareAndSet(b, i, heldFloat(b, i, FLOAT_BIG), Float.NaN));
        walk("constant FloatBig weakCompareAndSetPlain", (b, i) -> { while (!FLOAT_BIG.weakCompareAndSetPlain(b, i, heldFloat(b, i, FLOAT_BIG), Float.NaN)) { } return "swapped"; });
        walk("constant FloatBig weakCompareAndSet", (b, i) -> { while (!FLOAT_BIG.weakCompareAndSet(b, i, heldFloat(b, i, FLOAT_BIG), Float.NaN)) { } return "swapped"; });
        walk("constant FloatBig weakCompareAndSetAcquire", (b, i) -> { while (!FLOAT_BIG.weakCompareAndSetAcquire(b, i, heldFloat(b, i, FLOAT_BIG), Float.NaN)) { } return "swapped"; });
        walk("constant FloatBig weakCompareAndSetRelease", (b, i) -> { while (!FLOAT_BIG.weakCompareAndSetRelease(b, i, heldFloat(b, i, FLOAT_BIG), Float.NaN)) { } return "swapped"; });
        walk("constant FloatBig compareAndExchange", (b, i) -> (float) FLOAT_BIG.compareAndExchange(b, i, (float) 0, -0.0f) + " " + (float) FLOAT_BIG.compareAndExchange(b, i, heldFloat(b, i, FLOAT_BIG), Float.NaN));
        walk("constant FloatBig compareAndExchangeAcquire", (b, i) -> (float) FLOAT_BIG.compareAndExchangeAcquire(b, i, (float) 0, -0.0f) + " " + (float) FLOAT_BIG.compareAndExchangeAcquire(b, i, heldFloat(b, i, FLOAT_BIG), Float.NaN));
        walk("constant FloatBig compareAndExchangeRelease", (b, i) -> (float) FLOAT_BIG.compareAndExchangeRelease(b, i, (float) 0, -0.0f) + " " + (float) FLOAT_BIG.compareAndExchangeRelease(b, i, heldFloat(b, i, FLOAT_BIG), Float.NaN));
        walk("constant FloatBig getAndSet", (b, i) -> (float) FLOAT_BIG.getAndSet(b, i, -0.0f));
        walk("constant FloatBig getAndSetAcquire", (b, i) -> (float) FLOAT_BIG.getAndSetAcquire(b, i, -0.0f));
        walk("constant FloatBig getAndSetRelease", (b, i) -> (float) FLOAT_BIG.getAndSetRelease(b, i, -0.0f));
        walk("constant FloatBig getAndAdd", (b, i) -> (float) FLOAT_BIG.getAndAdd(b, i, -0.0f));
        walk("constant FloatBig getAndAddAcquire", (b, i) -> (float) FLOAT_BIG.getAndAddAcquire(b, i, -0.0f));
        walk("constant FloatBig getAndAddRelease", (b, i) -> (float) FLOAT_BIG.getAndAddRelease(b, i, -0.0f));
        walk("constant FloatBig getAndBitwiseOr", (b, i) -> (float) FLOAT_BIG.getAndBitwiseOr(b, i, -0.0f));
        walk("constant FloatBig getAndBitwiseOrAcquire", (b, i) -> (float) FLOAT_BIG.getAndBitwiseOrAcquire(b, i, -0.0f));
        walk("constant FloatBig getAndBitwiseOrRelease", (b, i) -> (float) FLOAT_BIG.getAndBitwiseOrRelease(b, i, -0.0f));
        walk("constant FloatBig getAndBitwiseAnd", (b, i) -> (float) FLOAT_BIG.getAndBitwiseAnd(b, i, -0.0f));
        walk("constant FloatBig getAndBitwiseAndAcquire", (b, i) -> (float) FLOAT_BIG.getAndBitwiseAndAcquire(b, i, -0.0f));
        walk("constant FloatBig getAndBitwiseAndRelease", (b, i) -> (float) FLOAT_BIG.getAndBitwiseAndRelease(b, i, -0.0f));
        walk("constant FloatBig getAndBitwiseXor", (b, i) -> (float) FLOAT_BIG.getAndBitwiseXor(b, i, -0.0f));
        walk("constant FloatBig getAndBitwiseXorAcquire", (b, i) -> (float) FLOAT_BIG.getAndBitwiseXorAcquire(b, i, -0.0f));
        walk("constant FloatBig getAndBitwiseXorRelease", (b, i) -> (float) FLOAT_BIG.getAndBitwiseXorRelease(b, i, -0.0f));
    }

    private static void computedFloatBig(VarHandle h) {
        walk("computed FloatBig get", (b, i) -> (float) h.get(b, i));
        walk("computed FloatBig getVolatile", (b, i) -> (float) h.getVolatile(b, i));
        walk("computed FloatBig getAcquire", (b, i) -> (float) h.getAcquire(b, i));
        walk("computed FloatBig getOpaque", (b, i) -> (float) h.getOpaque(b, i));
        walk("computed FloatBig set", (b, i) -> { h.set(b, i, -0.0f); return "set"; });
        walk("computed FloatBig setVolatile", (b, i) -> { h.setVolatile(b, i, -0.0f); return "set"; });
        walk("computed FloatBig setRelease", (b, i) -> { h.setRelease(b, i, -0.0f); return "set"; });
        walk("computed FloatBig setOpaque", (b, i) -> { h.setOpaque(b, i, -0.0f); return "set"; });
        walk("computed FloatBig compareAndSet", (b, i) -> h.compareAndSet(b, i, (float) 0, -0.0f) + " " + h.compareAndSet(b, i, heldFloat(b, i, h), Float.NaN));
        walk("computed FloatBig weakCompareAndSetPlain", (b, i) -> { while (!h.weakCompareAndSetPlain(b, i, heldFloat(b, i, h), Float.NaN)) { } return "swapped"; });
        walk("computed FloatBig weakCompareAndSet", (b, i) -> { while (!h.weakCompareAndSet(b, i, heldFloat(b, i, h), Float.NaN)) { } return "swapped"; });
        walk("computed FloatBig weakCompareAndSetAcquire", (b, i) -> { while (!h.weakCompareAndSetAcquire(b, i, heldFloat(b, i, h), Float.NaN)) { } return "swapped"; });
        walk("computed FloatBig weakCompareAndSetRelease", (b, i) -> { while (!h.weakCompareAndSetRelease(b, i, heldFloat(b, i, h), Float.NaN)) { } return "swapped"; });
        walk("computed FloatBig compareAndExchange", (b, i) -> (float) h.compareAndExchange(b, i, (float) 0, -0.0f) + " " + (float) h.compareAndExchange(b, i, heldFloat(b, i, h), Float.NaN));
        walk("computed FloatBig compareAndExchangeAcquire", (b, i) -> (float) h.compareAndExchangeAcquire(b, i, (float) 0, -0.0f) + " " + (float) h.compareAndExchangeAcquire(b, i, heldFloat(b, i, h), Float.NaN));
        walk("computed FloatBig compareAndExchangeRelease", (b, i) -> (float) h.compareAndExchangeRelease(b, i, (float) 0, -0.0f) + " " + (float) h.compareAndExchangeRelease(b, i, heldFloat(b, i, h), Float.NaN));
        walk("computed FloatBig getAndSet", (b, i) -> (float) h.getAndSet(b, i, -0.0f));
        walk("computed FloatBig getAndSetAcquire", (b, i) -> (float) h.getAndSetAcquire(b, i, -0.0f));
        walk("computed FloatBig getAndSetRelease", (b, i) -> (float) h.getAndSetRelease(b, i, -0.0f));
        walk("computed FloatBig getAndAdd", (b, i) -> (float) h.getAndAdd(b, i, -0.0f));
        walk("computed FloatBig getAndAddAcquire", (b, i) -> (float) h.getAndAddAcquire(b, i, -0.0f));
        walk("computed FloatBig getAndAddRelease", (b, i) -> (float) h.getAndAddRelease(b, i, -0.0f));
        walk("computed FloatBig getAndBitwiseOr", (b, i) -> (float) h.getAndBitwiseOr(b, i, -0.0f));
        walk("computed FloatBig getAndBitwiseOrAcquire", (b, i) -> (float) h.getAndBitwiseOrAcquire(b, i, -0.0f));
        walk("computed FloatBig getAndBitwiseOrRelease", (b, i) -> (float) h.getAndBitwiseOrRelease(b, i, -0.0f));
        walk("computed FloatBig getAndBitwiseAnd", (b, i) -> (float) h.getAndBitwiseAnd(b, i, -0.0f));
        walk("computed FloatBig getAndBitwiseAndAcquire", (b, i) -> (float) h.getAndBitwiseAndAcquire(b, i, -0.0f));
        walk("computed FloatBig getAndBitwiseAndRelease", (b, i) -> (float) h.getAndBitwiseAndRelease(b, i, -0.0f));
        walk("computed FloatBig getAndBitwiseXor", (b, i) -> (float) h.getAndBitwiseXor(b, i, -0.0f));
        walk("computed FloatBig getAndBitwiseXorAcquire", (b, i) -> (float) h.getAndBitwiseXorAcquire(b, i, -0.0f));
        walk("computed FloatBig getAndBitwiseXorRelease", (b, i) -> (float) h.getAndBitwiseXorRelease(b, i, -0.0f));
    }

    private static void constantFloatLittle() {
        walk("constant FloatLittle get", (b, i) -> (float) FLOAT_LITTLE.get(b, i));
        walk("constant FloatLittle getVolatile", (b, i) -> (float) FLOAT_LITTLE.getVolatile(b, i));
        walk("constant FloatLittle getAcquire", (b, i) -> (float) FLOAT_LITTLE.getAcquire(b, i));
        walk("constant FloatLittle getOpaque", (b, i) -> (float) FLOAT_LITTLE.getOpaque(b, i));
        walk("constant FloatLittle set", (b, i) -> { FLOAT_LITTLE.set(b, i, -0.0f); return "set"; });
        walk("constant FloatLittle setVolatile", (b, i) -> { FLOAT_LITTLE.setVolatile(b, i, -0.0f); return "set"; });
        walk("constant FloatLittle setRelease", (b, i) -> { FLOAT_LITTLE.setRelease(b, i, -0.0f); return "set"; });
        walk("constant FloatLittle setOpaque", (b, i) -> { FLOAT_LITTLE.setOpaque(b, i, -0.0f); return "set"; });
        walk("constant FloatLittle compareAndSet", (b, i) -> FLOAT_LITTLE.compareAndSet(b, i, (float) 0, -0.0f) + " " + FLOAT_LITTLE.compareAndSet(b, i, heldFloat(b, i, FLOAT_LITTLE), Float.NaN));
        walk("constant FloatLittle weakCompareAndSetPlain", (b, i) -> { while (!FLOAT_LITTLE.weakCompareAndSetPlain(b, i, heldFloat(b, i, FLOAT_LITTLE), Float.NaN)) { } return "swapped"; });
        walk("constant FloatLittle weakCompareAndSet", (b, i) -> { while (!FLOAT_LITTLE.weakCompareAndSet(b, i, heldFloat(b, i, FLOAT_LITTLE), Float.NaN)) { } return "swapped"; });
        walk("constant FloatLittle weakCompareAndSetAcquire", (b, i) -> { while (!FLOAT_LITTLE.weakCompareAndSetAcquire(b, i, heldFloat(b, i, FLOAT_LITTLE), Float.NaN)) { } return "swapped"; });
        walk("constant FloatLittle weakCompareAndSetRelease", (b, i) -> { while (!FLOAT_LITTLE.weakCompareAndSetRelease(b, i, heldFloat(b, i, FLOAT_LITTLE), Float.NaN)) { } return "swapped"; });
        walk("constant FloatLittle compareAndExchange", (b, i) -> (float) FLOAT_LITTLE.compareAndExchange(b, i, (float) 0, -0.0f) + " " + (float) FLOAT_LITTLE.compareAndExchange(b, i, heldFloat(b, i, FLOAT_LITTLE), Float.NaN));
        walk("constant FloatLittle compareAndExchangeAcquire", (b, i) -> (float) FLOAT_LITTLE.compareAndExchangeAcquire(b, i, (float) 0, -0.0f) + " " + (float) FLOAT_LITTLE.compareAndExchangeAcquire(b, i, heldFloat(b, i, FLOAT_LITTLE), Float.NaN));
        walk("constant FloatLittle compareAndExchangeRelease", (b, i) -> (float) FLOAT_LITTLE.compareAndExchangeRelease(b, i, (float) 0, -0.0f) + " " + (float) FLOAT_LITTLE.compareAndExchangeRelease(b, i, heldFloat(b, i, FLOAT_LITTLE), Float.NaN));
        walk("constant FloatLittle getAndSet", (b, i) -> (float) FLOAT_LITTLE.getAndSet(b, i, -0.0f));
        walk("constant FloatLittle getAndSetAcquire", (b, i) -> (float) FLOAT_LITTLE.getAndSetAcquire(b, i, -0.0f));
        walk("constant FloatLittle getAndSetRelease", (b, i) -> (float) FLOAT_LITTLE.getAndSetRelease(b, i, -0.0f));
        walk("constant FloatLittle getAndAdd", (b, i) -> (float) FLOAT_LITTLE.getAndAdd(b, i, -0.0f));
        walk("constant FloatLittle getAndAddAcquire", (b, i) -> (float) FLOAT_LITTLE.getAndAddAcquire(b, i, -0.0f));
        walk("constant FloatLittle getAndAddRelease", (b, i) -> (float) FLOAT_LITTLE.getAndAddRelease(b, i, -0.0f));
        walk("constant FloatLittle getAndBitwiseOr", (b, i) -> (float) FLOAT_LITTLE.getAndBitwiseOr(b, i, -0.0f));
        walk("constant FloatLittle getAndBitwiseOrAcquire", (b, i) -> (float) FLOAT_LITTLE.getAndBitwiseOrAcquire(b, i, -0.0f));
        walk("constant FloatLittle getAndBitwiseOrRelease", (b, i) -> (float) FLOAT_LITTLE.getAndBitwiseOrRelease(b, i, -0.0f));
        walk("constant FloatLittle getAndBitwiseAnd", (b, i) -> (float) FLOAT_LITTLE.getAndBitwiseAnd(b, i, -0.0f));
        walk("constant FloatLittle getAndBitwiseAndAcquire", (b, i) -> (float) FLOAT_LITTLE.getAndBitwiseAndAcquire(b, i, -0.0f));
        walk("constant FloatLittle getAndBitwiseAndRelease", (b, i) -> (float) FLOAT_LITTLE.getAndBitwiseAndRelease(b, i, -0.0f));
        walk("constant FloatLittle getAndBitwiseXor", (b, i) -> (float) FLOAT_LITTLE.getAndBitwiseXor(b, i, -0.0f));
        walk("constant FloatLittle getAndBitwiseXorAcquire", (b, i) -> (float) FLOAT_LITTLE.getAndBitwiseXorAcquire(b, i, -0.0f));
        walk("constant FloatLittle getAndBitwiseXorRelease", (b, i) -> (float) FLOAT_LITTLE.getAndBitwiseXorRelease(b, i, -0.0f));
    }

    private static void computedFloatLittle(VarHandle h) {
        walk("computed FloatLittle get", (b, i) -> (float) h.get(b, i));
        walk("computed FloatLittle getVolatile", (b, i) -> (float) h.getVolatile(b, i));
        walk("computed FloatLittle getAcquire", (b, i) -> (float) h.getAcquire(b, i));
        walk("computed FloatLittle getOpaque", (b, i) -> (float) h.getOpaque(b, i));
        walk("computed FloatLittle set", (b, i) -> { h.set(b, i, -0.0f); return "set"; });
        walk("computed FloatLittle setVolatile", (b, i) -> { h.setVolatile(b, i, -0.0f); return "set"; });
        walk("computed FloatLittle setRelease", (b, i) -> { h.setRelease(b, i, -0.0f); return "set"; });
        walk("computed FloatLittle setOpaque", (b, i) -> { h.setOpaque(b, i, -0.0f); return "set"; });
        walk("computed FloatLittle compareAndSet", (b, i) -> h.compareAndSet(b, i, (float) 0, -0.0f) + " " + h.compareAndSet(b, i, heldFloat(b, i, h), Float.NaN));
        walk("computed FloatLittle weakCompareAndSetPlain", (b, i) -> { while (!h.weakCompareAndSetPlain(b, i, heldFloat(b, i, h), Float.NaN)) { } return "swapped"; });
        walk("computed FloatLittle weakCompareAndSet", (b, i) -> { while (!h.weakCompareAndSet(b, i, heldFloat(b, i, h), Float.NaN)) { } return "swapped"; });
        walk("computed FloatLittle weakCompareAndSetAcquire", (b, i) -> { while (!h.weakCompareAndSetAcquire(b, i, heldFloat(b, i, h), Float.NaN)) { } return "swapped"; });
        walk("computed FloatLittle weakCompareAndSetRelease", (b, i) -> { while (!h.weakCompareAndSetRelease(b, i, heldFloat(b, i, h), Float.NaN)) { } return "swapped"; });
        walk("computed FloatLittle compareAndExchange", (b, i) -> (float) h.compareAndExchange(b, i, (float) 0, -0.0f) + " " + (float) h.compareAndExchange(b, i, heldFloat(b, i, h), Float.NaN));
        walk("computed FloatLittle compareAndExchangeAcquire", (b, i) -> (float) h.compareAndExchangeAcquire(b, i, (float) 0, -0.0f) + " " + (float) h.compareAndExchangeAcquire(b, i, heldFloat(b, i, h), Float.NaN));
        walk("computed FloatLittle compareAndExchangeRelease", (b, i) -> (float) h.compareAndExchangeRelease(b, i, (float) 0, -0.0f) + " " + (float) h.compareAndExchangeRelease(b, i, heldFloat(b, i, h), Float.NaN));
        walk("computed FloatLittle getAndSet", (b, i) -> (float) h.getAndSet(b, i, -0.0f));
        walk("computed FloatLittle getAndSetAcquire", (b, i) -> (float) h.getAndSetAcquire(b, i, -0.0f));
        walk("computed FloatLittle getAndSetRelease", (b, i) -> (float) h.getAndSetRelease(b, i, -0.0f));
        walk("computed FloatLittle getAndAdd", (b, i) -> (float) h.getAndAdd(b, i, -0.0f));
        walk("computed FloatLittle getAndAddAcquire", (b, i) -> (float) h.getAndAddAcquire(b, i, -0.0f));
        walk("computed FloatLittle getAndAddRelease", (b, i) -> (float) h.getAndAddRelease(b, i, -0.0f));
        walk("computed FloatLittle getAndBitwiseOr", (b, i) -> (float) h.getAndBitwiseOr(b, i, -0.0f));
        walk("computed FloatLittle getAndBitwiseOrAcquire", (b, i) -> (float) h.getAndBitwiseOrAcquire(b, i, -0.0f));
        walk("computed FloatLittle getAndBitwiseOrRelease", (b, i) -> (float) h.getAndBitwiseOrRelease(b, i, -0.0f));
        walk("computed FloatLittle getAndBitwiseAnd", (b, i) -> (float) h.getAndBitwiseAnd(b, i, -0.0f));
        walk("computed FloatLittle getAndBitwiseAndAcquire", (b, i) -> (float) h.getAndBitwiseAndAcquire(b, i, -0.0f));
        walk("computed FloatLittle getAndBitwiseAndRelease", (b, i) -> (float) h.getAndBitwiseAndRelease(b, i, -0.0f));
        walk("computed FloatLittle getAndBitwiseXor", (b, i) -> (float) h.getAndBitwiseXor(b, i, -0.0f));
        walk("computed FloatLittle getAndBitwiseXorAcquire", (b, i) -> (float) h.getAndBitwiseXorAcquire(b, i, -0.0f));
        walk("computed FloatLittle getAndBitwiseXorRelease", (b, i) -> (float) h.getAndBitwiseXorRelease(b, i, -0.0f));
    }

    private static void constantDoubleBig() {
        walk("constant DoubleBig get", (b, i) -> (double) DOUBLE_BIG.get(b, i));
        walk("constant DoubleBig getVolatile", (b, i) -> (double) DOUBLE_BIG.getVolatile(b, i));
        walk("constant DoubleBig getAcquire", (b, i) -> (double) DOUBLE_BIG.getAcquire(b, i));
        walk("constant DoubleBig getOpaque", (b, i) -> (double) DOUBLE_BIG.getOpaque(b, i));
        walk("constant DoubleBig set", (b, i) -> { DOUBLE_BIG.set(b, i, -0.0); return "set"; });
        walk("constant DoubleBig setVolatile", (b, i) -> { DOUBLE_BIG.setVolatile(b, i, -0.0); return "set"; });
        walk("constant DoubleBig setRelease", (b, i) -> { DOUBLE_BIG.setRelease(b, i, -0.0); return "set"; });
        walk("constant DoubleBig setOpaque", (b, i) -> { DOUBLE_BIG.setOpaque(b, i, -0.0); return "set"; });
        walk("constant DoubleBig compareAndSet", (b, i) -> DOUBLE_BIG.compareAndSet(b, i, (double) 0, -0.0) + " " + DOUBLE_BIG.compareAndSet(b, i, heldDouble(b, i, DOUBLE_BIG), Double.NaN));
        walk("constant DoubleBig weakCompareAndSetPlain", (b, i) -> { while (!DOUBLE_BIG.weakCompareAndSetPlain(b, i, heldDouble(b, i, DOUBLE_BIG), Double.NaN)) { } return "swapped"; });
        walk("constant DoubleBig weakCompareAndSet", (b, i) -> { while (!DOUBLE_BIG.weakCompareAndSet(b, i, heldDouble(b, i, DOUBLE_BIG), Double.NaN)) { } return "swapped"; });
        walk("constant DoubleBig weakCompareAndSetAcquire", (b, i) -> { while (!DOUBLE_BIG.weakCompareAndSetAcquire(b, i, heldDouble(b, i, DOUBLE_BIG), Double.NaN)) { } return "swapped"; });
        walk("constant DoubleBig weakCompareAndSetRelease", (b, i) -> { while (!DOUBLE_BIG.weakCompareAndSetRelease(b, i, heldDouble(b, i, DOUBLE_BIG), Double.NaN)) { } return "swapped"; });
        walk("constant DoubleBig compareAndExchange", (b, i) -> (double) DOUBLE_BIG.compareAndExchange(b, i, (double) 0, -0.0) + " " + (double) DOUBLE_BIG.compareAndExchange(b, i, heldDouble(b, i, DOUBLE_BIG), Double.NaN));
        walk("constant DoubleBig compareAndExchangeAcquire", (b, i) -> (double) DOUBLE_BIG.compareAndExchangeAcquire(b, i, (double) 0, -0.0) + " " + (double) DOUBLE_BIG.compareAndExchangeAcquire(b, i, heldDouble(b, i, DOUBLE_BIG), Double.NaN));
        walk("constant DoubleBig compareAndExchangeRelease", (b, i) -> (double) DOUBLE_BIG.compareAndExchangeRelease(b, i, (double) 0, -0.0) + " " + (double) DOUBLE_BIG.compareAndExchangeRelease(b, i, heldDouble(b, i, DOUBLE_BIG), Double.NaN));
        walk("constant DoubleBig getAndSet", (b, i) -> (double) DOUBLE_BIG.getAndSet(b, i, -0.0));
        walk("constant DoubleBig getAndSetAcquire", (b, i) -> (double) DOUBLE_BIG.getAndSetAcquire(b, i, -0.0));
        walk("constant DoubleBig getAndSetRelease", (b, i) -> (double) DOUBLE_BIG.getAndSetRelease(b, i, -0.0));
        walk("constant DoubleBig getAndAdd", (b, i) -> (double) DOUBLE_BIG.getAndAdd(b, i, -0.0));
        walk("constant DoubleBig getAndAddAcquire", (b, i) -> (double) DOUBLE_BIG.getAndAddAcquire(b, i, -0.0));
        walk("constant DoubleBig getAndAddRelease", (b, i) -> (double) DOUBLE_BIG.getAndAddRelease(b, i, -0.0));
        walk("constant DoubleBig getAndBitwiseOr", (b, i) -> (double) DOUBLE_BIG.getAndBitwiseOr(b, i, -0.0));
        walk("constant DoubleBig getAndBitwiseOrAcquire", (b, i) -> (double) DOUBLE_BIG.getAndBitwiseOrAcquire(b, i, -0.0));
        walk("constant DoubleBig getAndBitwiseOrRelease", (b, i) -> (double) DOUBLE_BIG.getAndBitwiseOrRelease(b, i, -0.0));
        walk("constant DoubleBig getAndBitwiseAnd", (b, i) -> (double) DOUBLE_BIG.getAndBitwiseAnd(b, i, -0.0));
        walk("constant DoubleBig getAndBitwiseAndAcquire", (b, i) -> (double) DOUBLE_BIG.getAndBitwiseAndAcquire(b, i, -0.0));
        walk("constant DoubleBig getAndBitwiseAndRelease", (b, i) -> (double) DOUBLE_BIG.getAndBitwiseAndRelease(b, i, -0.0));
        walk("constant DoubleBig getAndBitwiseXor", (b, i) -> (double) DOUBLE_BIG.getAndBitwiseXor(b, i, -0.0));
        walk("constant DoubleBig getAndBitwiseXorAcquire", (b, i) -> (double) DOUBLE_BIG.getAndBitwiseXorAcquire(b, i, -0.0));
        walk("constant DoubleBig getAndBitwiseXorRelease", (b, i) -> (double) DOUBLE_BIG.getAndBitwiseXorRelease(b, i, -0.0));
    }

    private static void computedDoubleBig(VarHandle h) {
        walk("computed DoubleBig get", (b, i) -> (double) h.get(b, i));
        walk("computed DoubleBig getVolatile", (b, i) -> (double) h.getVolatile(b, i));
        walk("computed DoubleBig getAcquire", (b, i) -> (double) h.getAcquire(b, i));
        walk("computed DoubleBig getOpaque", (b, i) -> (double) h.getOpaque(b, i));
        walk("computed DoubleBig set", (b, i) -> { h.set(b, i, -0.0); return "set"; });
        walk("computed DoubleBig setVolatile", (b, i) -> { h.setVolatile(b, i, -0.0); return "set"; });
        walk("computed DoubleBig setRelease", (b, i) -> { h.setRelease(b, i, -0.0); return "set"; });
        walk("computed DoubleBig setOpaque", (b, i) -> { h.setOpaque(b, i, -0.0); return "set"; });
        walk("computed DoubleBig compareAndSet", (b, i) -> h.compareAndSet(b, i, (double) 0, -0.0) + " " + h.compareAndSet(b, i, heldDouble(b, i, h), Double.NaN));
        walk("computed DoubleBig weakCompareAndSetPlain", (b, i) -> { while (!h.weakCompareAndSetPlain(b, i, heldDouble(b, i, h), Double.NaN)) { } return "swapped"; });
        walk("computed DoubleBig weakCompareAndSet", (b, i) -> { while (!h.weakCompareAndSet(b, i, heldDouble(b, i, h), Double.NaN)) { } return "swapped"; });
        walk("computed DoubleBig weakCompareAndSetAcquire", (b, i) -> { while (!h.weakCompareAndSetAcquire(b, i, heldDouble(b, i, h), Double.NaN)) { } return "swapped"; });
        walk("computed DoubleBig weakCompareAndSetRelease", (b, i) -> { while (!h.weakCompareAndSetRelease(b, i, heldDouble(b, i, h), Double.NaN)) { } return "swapped"; });
        walk("computed DoubleBig compareAndExchange", (b, i) -> (double) h.compareAndExchange(b, i, (double) 0, -0.0) + " " + (double) h.compareAndExchange(b, i, heldDouble(b, i, h), Double.NaN));
        walk("computed DoubleBig compareAndExchangeAcquire", (b, i) -> (double) h.compareAndExchangeAcquire(b, i, (double) 0, -0.0) + " " + (double) h.compareAndExchangeAcquire(b, i, heldDouble(b, i, h), Double.NaN));
        walk("computed DoubleBig compareAndExchangeRelease", (b, i) -> (double) h.compareAndExchangeRelease(b, i, (double) 0, -0.0) + " " + (double) h.compareAndExchangeRelease(b, i, heldDouble(b, i, h), Double.NaN));
        walk("computed DoubleBig getAndSet", (b, i) -> (double) h.getAndSet(b, i, -0.0));
        walk("computed DoubleBig getAndSetAcquire", (b, i) -> (double) h.getAndSetAcquire(b, i, -0.0));
        walk("computed DoubleBig getAndSetRelease", (b, i) -> (double) h.getAndSetRelease(b, i, -0.0));
        walk("computed DoubleBig getAndAdd", (b, i) -> (double) h.getAndAdd(b, i, -0.0));
        walk("computed DoubleBig getAndAddAcquire", (b, i) -> (double) h.getAndAddAcquire(b, i, -0.0));
        walk("computed DoubleBig getAndAddRelease", (b, i) -> (double) h.getAndAddRelease(b, i, -0.0));
        walk("computed DoubleBig getAndBitwiseOr", (b, i) -> (double) h.getAndBitwiseOr(b, i, -0.0));
        walk("computed DoubleBig getAndBitwiseOrAcquire", (b, i) -> (double) h.getAndBitwiseOrAcquire(b, i, -0.0));
        walk("computed DoubleBig getAndBitwiseOrRelease", (b, i) -> (double) h.getAndBitwiseOrRelease(b, i, -0.0));
        walk("computed DoubleBig getAndBitwiseAnd", (b, i) -> (double) h.getAndBitwiseAnd(b, i, -0.0));
        walk("computed DoubleBig getAndBitwiseAndAcquire", (b, i) -> (double) h.getAndBitwiseAndAcquire(b, i, -0.0));
        walk("computed DoubleBig getAndBitwiseAndRelease", (b, i) -> (double) h.getAndBitwiseAndRelease(b, i, -0.0));
        walk("computed DoubleBig getAndBitwiseXor", (b, i) -> (double) h.getAndBitwiseXor(b, i, -0.0));
        walk("computed DoubleBig getAndBitwiseXorAcquire", (b, i) -> (double) h.getAndBitwiseXorAcquire(b, i, -0.0));
        walk("computed DoubleBig getAndBitwiseXorRelease", (b, i) -> (double) h.getAndBitwiseXorRelease(b, i, -0.0));
    }

    private static void constantDoubleLittle() {
        walk("constant DoubleLittle get", (b, i) -> (double) DOUBLE_LITTLE.get(b, i));
        walk("constant DoubleLittle getVolatile", (b, i) -> (double) DOUBLE_LITTLE.getVolatile(b, i));
        walk("constant DoubleLittle getAcquire", (b, i) -> (double) DOUBLE_LITTLE.getAcquire(b, i));
        walk("constant DoubleLittle getOpaque", (b, i) -> (double) DOUBLE_LITTLE.getOpaque(b, i));
        walk("constant DoubleLittle set", (b, i) -> { DOUBLE_LITTLE.set(b, i, -0.0); return "set"; });
        walk("constant DoubleLittle setVolatile", (b, i) -> { DOUBLE_LITTLE.setVolatile(b, i, -0.0); return "set"; });
        walk("constant DoubleLittle setRelease", (b, i) -> { DOUBLE_LITTLE.setRelease(b, i, -0.0); return "set"; });
        walk("constant DoubleLittle setOpaque", (b, i) -> { DOUBLE_LITTLE.setOpaque(b, i, -0.0); return "set"; });
        walk("constant DoubleLittle compareAndSet", (b, i) -> DOUBLE_LITTLE.compareAndSet(b, i, (double) 0, -0.0) + " " + DOUBLE_LITTLE.compareAndSet(b, i, heldDouble(b, i, DOUBLE_LITTLE), Double.NaN));
        walk("constant DoubleLittle weakCompareAndSetPlain", (b, i) -> { while (!DOUBLE_LITTLE.weakCompareAndSetPlain(b, i, heldDouble(b, i, DOUBLE_LITTLE), Double.NaN)) { } return "swapped"; });
        walk("constant DoubleLittle weakCompareAndSet", (b, i) -> { while (!DOUBLE_LITTLE.weakCompareAndSet(b, i, heldDouble(b, i, DOUBLE_LITTLE), Double.NaN)) { } return "swapped"; });
        walk("constant DoubleLittle weakCompareAndSetAcquire", (b, i) -> { while (!DOUBLE_LITTLE.weakCompareAndSetAcquire(b, i, heldDouble(b, i, DOUBLE_LITTLE), Double.NaN)) { } return "swapped"; });
        walk("constant DoubleLittle weakCompareAndSetRelease", (b, i) -> { while (!DOUBLE_LITTLE.weakCompareAndSetRelease(b, i, heldDouble(b, i, DOUBLE_LITTLE), Double.NaN)) { } return "swapped"; });
        walk("constant DoubleLittle compareAndExchange", (b, i) -> (double) DOUBLE_LITTLE.compareAndExchange(b, i, (double) 0, -0.0) + " " + (double) DOUBLE_LITTLE.compareAndExchange(b, i, heldDouble(b, i, DOUBLE_LITTLE), Double.NaN));
        walk("constant DoubleLittle compareAndExchangeAcquire", (b, i) -> (double) DOUBLE_LITTLE.compareAndExchangeAcquire(b, i, (double) 0, -0.0) + " " + (double) DOUBLE_LITTLE.compareAndExchangeAcquire(b, i, heldDouble(b, i, DOUBLE_LITTLE), Double.NaN));
        walk("constant DoubleLittle compareAndExchangeRelease", (b, i) -> (double) DOUBLE_LITTLE.compareAndExchangeRelease(b, i, (double) 0, -0.0) + " " + (double) DOUBLE_LITTLE.compareAndExchangeRelease(b, i, heldDouble(b, i, DOUBLE_LITTLE), Double.NaN));
        walk("constant DoubleLittle getAndSet", (b, i) -> (double) DOUBLE_LITTLE.getAndSet(b, i, -0.0));
        walk("constant DoubleLittle getAndSetAcquire", (b, i) -> (double) DOUBLE_LITTLE.getAndSetAcquire(b, i, -0.0));
        walk("constant DoubleLittle getAndSetRelease", (b, i) -> (double) DOUBLE_LITTLE.getAndSetRelease(b, i, -0.0));
        walk("constant DoubleLittle getAndAdd", (b, i) -> (double) DOUBLE_LITTLE.getAndAdd(b, i, -0.0));
        walk("constant DoubleLittle getAndAddAcquire", (b, i) -> (double) DOUBLE_LITTLE.getAndAddAcquire(b, i, -0.0));
        walk("constant DoubleLittle getAndAddRelease", (b, i) -> (double) DOUBLE_LITTLE.getAndAddRelease(b, i, -0.0));
        walk("constant DoubleLittle getAndBitwiseOr", (b, i) -> (double) DOUBLE_LITTLE.getAndBitwiseOr(b, i, -0.0));
        walk("constant DoubleLittle getAndBitwiseOrAcquire", (b, i) -> (double) DOUBLE_LITTLE.getAndBitwiseOrAcquire(b, i, -0.0));
        walk("constant DoubleLittle getAndBitwiseOrRelease", (b, i) -> (double) DOUBLE_LITTLE.getAndBitwiseOrRelease(b, i, -0.0));
        walk("constant DoubleLittle getAndBitwiseAnd", (b, i) -> (double) DOUBLE_LITTLE.getAndBitwiseAnd(b, i, -0.0));
        walk("constant DoubleLittle getAndBitwiseAndAcquire", (b, i) -> (double) DOUBLE_LITTLE.getAndBitwiseAndAcquire(b, i, -0.0));
        walk("constant DoubleLittle getAndBitwiseAndRelease", (b, i) -> (double) DOUBLE_LITTLE.getAndBitwiseAndRelease(b, i, -0.0));
        walk("constant DoubleLittle getAndBitwiseXor", (b, i) -> (double) DOUBLE_LITTLE.getAndBitwiseXor(b, i, -0.0));
        walk("constant DoubleLittle getAndBitwiseXorAcquire", (b, i) -> (double) DOUBLE_LITTLE.getAndBitwiseXorAcquire(b, i, -0.0));
        walk("constant DoubleLittle getAndBitwiseXorRelease", (b, i) -> (double) DOUBLE_LITTLE.getAndBitwiseXorRelease(b, i, -0.0));
    }

    private static void computedDoubleLittle(VarHandle h) {
        walk("computed DoubleLittle get", (b, i) -> (double) h.get(b, i));
        walk("computed DoubleLittle getVolatile", (b, i) -> (double) h.getVolatile(b, i));
        walk("computed DoubleLittle getAcquire", (b, i) -> (double) h.getAcquire(b, i));
        walk("computed DoubleLittle getOpaque", (b, i) -> (double) h.getOpaque(b, i));
        walk("computed DoubleLittle set", (b, i) -> { h.set(b, i, -0.0); return "set"; });
        walk("computed DoubleLittle setVolatile", (b, i) -> { h.setVolatile(b, i, -0.0); return "set"; });
        walk("computed DoubleLittle setRelease", (b, i) -> { h.setRelease(b, i, -0.0); return "set"; });
        walk("computed DoubleLittle setOpaque", (b, i) -> { h.setOpaque(b, i, -0.0); return "set"; });
        walk("computed DoubleLittle compareAndSet", (b, i) -> h.compareAndSet(b, i, (double) 0, -0.0) + " " + h.compareAndSet(b, i, heldDouble(b, i, h), Double.NaN));
        walk("computed DoubleLittle weakCompareAndSetPlain", (b, i) -> { while (!h.weakCompareAndSetPlain(b, i, heldDouble(b, i, h), Double.NaN)) { } return "swapped"; });
        walk("computed DoubleLittle weakCompareAndSet", (b, i) -> { while (!h.weakCompareAndSet(b, i, heldDouble(b, i, h), Double.NaN)) { } return "swapped"; });
        walk("computed DoubleLittle weakCompareAndSetAcquire", (b, i) -> { while (!h.weakCompareAndSetAcquire(b, i, heldDouble(b, i, h), Double.NaN)) { } return "swapped"; });
        walk("computed DoubleLittle weakCompareAndSetRelease", (b, i) -> { while (!h.weakCompareAndSetRelease(b, i, heldDouble(b, i, h), Double.NaN)) { } return "swapped"; });
        walk("computed DoubleLittle compareAndExchange", (b, i) -> (double) h.compareAndExchange(b, i, (double) 0, -0.0) + " " + (double) h.compareAndExchange(b, i, heldDouble(b, i, h), Double.NaN));
        walk("computed DoubleLittle compareAndExchangeAcquire", (b, i) -> (double) h.compareAndExchangeAcquire(b, i, (double) 0, -0.0) + " " + (double) h.compareAndExchangeAcquire(b, i, heldDouble(b, i, h), Double.NaN));
        walk("computed DoubleLittle compareAndExchangeRelease", (b, i) -> (double) h.compareAndExchangeRelease(b, i, (double) 0, -0.0) + " " + (double) h.compareAndExchangeRelease(b, i, heldDouble(b, i, h), Double.NaN));
        walk("computed DoubleLittle getAndSet", (b, i) -> (double) h.getAndSet(b, i, -0.0));
        walk("computed DoubleLittle getAndSetAcquire", (b, i) -> (double) h.getAndSetAcquire(b, i, -0.0));
        walk("computed DoubleLittle getAndSetRelease", (b, i) -> (double) h.getAndSetRelease(b, i, -0.0));
        walk("computed DoubleLittle getAndAdd", (b, i) -> (double) h.getAndAdd(b, i, -0.0));
        walk("computed DoubleLittle getAndAddAcquire", (b, i) -> (double) h.getAndAddAcquire(b, i, -0.0));
        walk("computed DoubleLittle getAndAddRelease", (b, i) -> (double) h.getAndAddRelease(b, i, -0.0));
        walk("computed DoubleLittle getAndBitwiseOr", (b, i) -> (double) h.getAndBitwiseOr(b, i, -0.0));
        walk("computed DoubleLittle getAndBitwiseOrAcquire", (b, i) -> (double) h.getAndBitwiseOrAcquire(b, i, -0.0));
        walk("computed DoubleLittle getAndBitwiseOrRelease", (b, i) -> (double) h.getAndBitwiseOrRelease(b, i, -0.0));
        walk("computed DoubleLittle getAndBitwiseAnd", (b, i) -> (double) h.getAndBitwiseAnd(b, i, -0.0));
        walk("computed DoubleLittle getAndBitwiseAndAcquire", (b, i) -> (double) h.getAndBitwiseAndAcquire(b, i, -0.0));
        walk("computed DoubleLittle getAndBitwiseAndRelease", (b, i) -> (double) h.getAndBitwiseAndRelease(b, i, -0.0));
        walk("computed DoubleLittle getAndBitwiseXor", (b, i) -> (double) h.getAndBitwiseXor(b, i, -0.0));
        walk("computed DoubleLittle getAndBitwiseXorAcquire", (b, i) -> (double) h.getAndBitwiseXorAcquire(b, i, -0.0));
        walk("computed DoubleLittle getAndBitwiseXorRelease", (b, i) -> (double) h.getAndBitwiseXorRelease(b, i, -0.0));
    }

    private static final Class<?>[] CLASSES = {short[].class, char[].class, int[].class, long[].class, float[].class,
        double[].class};

    private static VarHandle of(int index, ByteOrder order) {
        return MethodHandles.byteBufferViewVarHandle(CLASSES[index % CLASSES.length], order);
    }

    public static void main(String[] args) {
        constantShortBig();
        computedShortBig(of(0, ByteOrder.BIG_ENDIAN));
        constantShortLittle();
        computedShortLittle(of(0, ByteOrder.LITTLE_ENDIAN));
        constantCharBig();
        computedCharBig(of(1, ByteOrder.BIG_ENDIAN));
        constantCharLittle();
        computedCharLittle(of(1, ByteOrder.LITTLE_ENDIAN));
        constantIntBig();
        computedIntBig(of(2, ByteOrder.BIG_ENDIAN));
        constantIntLittle();
        computedIntLittle(of(2, ByteOrder.LITTLE_ENDIAN));
        constantLongBig();
        computedLongBig(of(3, ByteOrder.BIG_ENDIAN));
        constantLongLittle();
        computedLongLittle(of(3, ByteOrder.LITTLE_ENDIAN));
        constantFloatBig();
        computedFloatBig(of(4, ByteOrder.BIG_ENDIAN));
        constantFloatLittle();
        computedFloatLittle(of(4, ByteOrder.LITTLE_ENDIAN));
        constantDoubleBig();
        computedDoubleBig(of(5, ByteOrder.BIG_ENDIAN));
        constantDoubleLittle();
        computedDoubleLittle(of(5, ByteOrder.LITTLE_ENDIAN));
    }
}
