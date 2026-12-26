package java.nio;

/**
 * A read-only char buffer over a {@link CharSequence}, as {@link CharBuffer#wrap(CharSequence)}
 * returns. It reads the sequence as it is at each access and has no backing array.
 */
final class CharBufferOverSequence extends CharBufferImpl {
    private final CharSequence sequence;
    private final int start;
    private final int capacity;

    CharBufferOverSequence(CharSequence sequence, int start, int capacity, int position, int limit) {
        super(position, limit);
        this.sequence = sequence;
        this.start = start;
        this.capacity = capacity;
    }

    @Override
    CharBuffer duplicate(int start, int capacity, int position, int limit, boolean readOnly) {
        return new CharBufferOverSequence(sequence, this.start + start, capacity, position, limit);
    }

    @Override
    int capacityImpl() {
        return capacity;
    }

    @Override
    char getChar(int index) {
        // A String's charAt is compiled to a load here, and through CharSequence to two calls.
        if (sequence instanceof String string) {
            return string.charAt(start + index);
        }
        return sequence.charAt(start + index);
    }

    @Override
    void putChar(int index, char value) {
        throw new ReadOnlyBufferException();
    }

    @Override
    boolean isArrayPresent() {
        return false;
    }

    @Override
    char[] getArray() {
        throw new UnsupportedOperationException();
    }

    @Override
    int getArrayOffset() {
        throw new UnsupportedOperationException();
    }

    @Override
    boolean readOnly() {
        return true;
    }

    @Override
    public ByteOrder order() {
        return ByteOrder.nativeOrder();
    }

    @Override
    void getImpl(int index, char[] dst, int offset, int length) {
        for (int i = 0; i < length; ++i) {
            dst[offset + i] = sequence.charAt(start + index + i);
        }
    }

    @Override
    void putImpl(int index, char[] src, int offset, int length) {
        throw new ReadOnlyBufferException();
    }

    @Override
    void putImpl(int index, CharBuffer src, int offset, int length) {
        throw new ReadOnlyBufferException();
    }

    @Override
    void putImpl(int index, String src, int offset, int length) {
        throw new ReadOnlyBufferException();
    }
}
