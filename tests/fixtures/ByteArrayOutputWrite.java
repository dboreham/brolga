// `ByteArrayOutputStream.write(byte[],int,int)`: its bounds, and a source that is the stream's own buffer.
import java.io.ByteArrayOutputStream;
import java.util.Arrays;

public class ByteArrayOutputWrite {
    static class Open extends ByteArrayOutputStream {
        Open(int size) { super(size); }
        void again(int off, int len) { write(buf, off, len); }
        int room() { return buf.length; }
    }

    static void tried(ByteArrayOutputStream out, byte[] b, int off, int len) {
        try {
            out.write(b, off, len);
            System.out.println("wrote " + Arrays.toString(out.toByteArray()));
        } catch (RuntimeException e) {
            System.out.println(e.getClass().getName() + ", " + out.size() + " kept");
        }
    }

    public static void main(String[] args) {
        Open out = new Open(16);
        byte[] abc = {'a', 'b', 'c', 'd'};
        tried(out, abc, 1, 2);
        tried(out, abc, 4, 0);
        tried(out, abc, 3, 2);
        tried(out, abc, -1, 1);
        tried(out, abc, 0, -1);
        tried(out, abc, 1, Integer.MAX_VALUE);
        tried(out, null, 0, 0);
        // The source overlaps where the bytes go, without and with growth.
        out.again(0, 6);
        System.out.println(out + " " + out.size());
        Open small = new Open(4);
        small.write(abc, 0, 4);
        small.again(1, 3);
        System.out.println(small + " " + small.size());
    }
}
