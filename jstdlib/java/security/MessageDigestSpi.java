package java.security;

import java.nio.ByteBuffer;

public abstract class MessageDigestSpi {
    /** The most bytes a buffer without an accessible array is copied through at once. */
    private static final int COPY = 4096;

    public MessageDigestSpi() {
    }

    protected int engineGetDigestLength() {
        return 0;
    }

    protected abstract void engineUpdate(byte input);

    protected abstract void engineUpdate(byte[] input, int offset, int len);

    protected void engineUpdate(ByteBuffer input) {
        int count = input.remaining();
        if (count == 0) {
            return;
        }
        if (input.hasArray()) {
            engineUpdate(input.array(), input.arrayOffset() + input.position(), count);
            // An implementation that lowers the limit makes this throw, as on the JVM.
            input.position(input.position() + count);
        } else {
            updateWithoutArray(input, count);
        }
    }

    private void updateWithoutArray(ByteBuffer input, int count) {
        byte[] part = new byte[Math.min(count, COPY)];
        int chunks = count / part.length;
        for (int i = 0; i < chunks; i++) {
            transferFrom(input, part, part.length);
        }
        int tail = count % part.length;
        if (tail != 0) {
            transferFrom(input, part, tail);
        }
    }

    private void transferFrom(ByteBuffer input, byte[] part, int length) {
        input.get(part, 0, length);
        engineUpdate(part, 0, length);
    }

    protected abstract byte[] engineDigest();

    protected int engineDigest(byte[] buf, int offset, int len) throws DigestException {
        byte[] whole = engineDigest();
        boolean asked = whole.length <= len;
        if (asked && whole.length <= buf.length - offset) {
            System.arraycopy(whole, 0, buf, offset, whole.length);
            return whole.length;
        }
        throw new DigestException(asked
                ? "insufficient space in the output buffer to store the digest"
                : "partial digests not returned");
    }

    protected abstract void engineReset();

    @Override
    public Object clone() throws CloneNotSupportedException {
        // Object.clone would name the class in its message.
        if (!(this instanceof Cloneable)) {
            throw new CloneNotSupportedException();
        }
        return super.clone();
    }
}
