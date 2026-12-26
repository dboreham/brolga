// What Base64.Decoder says about input it refuses: the message for every byte value, the index
// after padding with other bytes in between, whether the two '=' must touch, the index when the
// input starts inside an array, and what reaches the destination before an error.
//
// Run: java tests/probes/Base64Decode.java
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Base64;

public class Base64Decode {
    static final Base64.Decoder[] DECODERS = {Base64.getDecoder(), Base64.getUrlDecoder(), Base64.getMimeDecoder()};
    static final String[] NAMES = {"basic", "url", "mime"};

    static String visible(String s) {
        return s.replace("\r", "\\r").replace("\n", "\\n");
    }

    static void into(int kind, String in) {
        byte[] dst = new byte[12];
        Arrays.fill(dst, (byte) '.');
        String result;
        try {
            result = "wrote " + DECODERS[kind].decode(in.getBytes(StandardCharsets.ISO_8859_1), dst);
        } catch (IllegalArgumentException e) {
            result = e.getMessage();
        }
        System.out.println(NAMES[kind] + " \"" + visible(in) + "\": " + result + " dst=" + new String(dst));
    }

    public static void main(String[] args) {
        for (int kind = 0; kind < 3; kind++) {
            StringBuilder out = new StringBuilder(NAMES[kind] + " third byte:");
            for (int b = 0; b < 256; b++) {
                byte[] in = {'Q', 'U', (byte) b, 'J'};
                try {
                    out.append(' ').append(b).append("->").append(DECODERS[kind].decode(in).length);
                } catch (IllegalArgumentException e) {
                    out.append(' ').append(b).append("->").append(e.getMessage().replace("Illegal base64 character", "illegal")
                            .replace("Input byte array has ", "").replace("Last unit does not have enough valid bits", "bits"));
                }
                out.append(';');
            }
            System.out.println(out);
        }
        String[] inputs = {"QQ==", "QQ=", "QQ==x", "QUI=", "QUI==", "QUI=*", "QUI=**x", "QQ==**x", "QQ==\r\n\r\nQQ", "QQ====",
            "QQ=*=", "QQ=\r\n=", "QQ=x=", "QQ*==", "QUI*=", "Q=", "Q*=", "*=", "=", "==", "Q=*", "Q=x", "QQ=*", "QQ=x", "QUJD=", "QUJD=x",
            "QUJD==", "QUJDQ", "QUJDQ=", "QUJDQQ", "QUJDQQ=", "QUJDQQ=x", "QUJDQ*", "QUJDQQ*", "QUJD*", "QUJDQUI=x", "QU*JD", "QUJ*D",
            "QQ==QUJD", "QUI=QUJD", "QUJDQUJD=", "QUJDQUJDQ", "QUJD\r\nQUJD\r\n", "Q\r\nU\r\nJ\r\nD", "\r\n", "*", "**", "Q", "QU*", "Q*U"};
        for (String in : inputs) {
            for (int kind : new int[] {0, 2}) {
                into(kind, in);
            }
        }
        // The input starts at index 3 of its array: by buffer, by slice and by a read-only buffer,
        // whose bytes the decoder can only copy.
        for (String in : new String[] {"QQ==x", "QU*J", "QUI=x", "Q", "QQ=", "QQ==**x"}) {
            byte[] array = ("..." + in + "...").getBytes(StandardCharsets.ISO_8859_1);
            ByteBuffer[] buffers = {ByteBuffer.wrap(array, 3, in.length()), ByteBuffer.wrap(array, 3, in.length()).slice(),
                ByteBuffer.wrap(array, 3, in.length()).asReadOnlyBuffer()};
            for (int kind : new int[] {0, 2}) {
                StringBuilder out = new StringBuilder(NAMES[kind] + " buffer \"" + visible(in) + "\":");
                for (ByteBuffer buffer : buffers) {
                    int position = buffer.position();
                    try {
                        ByteBuffer result = DECODERS[kind].decode(buffer.duplicate().position(position));
                        out.append(" wrote ").append(result.remaining()).append(';');
                    } catch (IllegalArgumentException e) {
                        out.append(' ').append(e.getMessage()).append(';');
                    }
                }
                System.out.println(out);
            }
        }
            // Pad counts after each unit length, the bits left over, and the URL decoder's ending.
        for (String in : new String[] {"Q==", "Q===", "QQ===", "QQ===x", "QUI=\r\n=", "=x", "=QUJD", "QUJD=QUJD", "QR", "QR==",
            "Qf", "QUJ", "QUJ=", "-_8=", "-_8=x", "-_+=", "QU J=", "QUJD QQ== "}) {
            for (int kind = 0; kind < 3; kind++) {
                into(kind, in);
            }
        }
        // What lies in the array beyond the buffer's limit is not read: here the second pad, a digit
        // and a pad.
        for (String[] c : new String[][] {{"QQ=", "="}, {"QQ", "=="}, {"QUJ", "D"}, {"QUI", "="}, {"Q", "UJD"}, {"QQ==", "x"}}) {
            byte[] array = (c[0] + c[1]).getBytes(StandardCharsets.ISO_8859_1);
            for (int kind = 0; kind < 3; kind++) {
                try {
                    ByteBuffer result = DECODERS[kind].decode(ByteBuffer.wrap(array, 0, c[0].length()));
                    System.out.println(NAMES[kind] + " limit \"" + c[0] + "|" + c[1] + "\": wrote " + result.remaining());
                } catch (IllegalArgumentException e) {
                    System.out.println(NAMES[kind] + " limit \"" + c[0] + "|" + c[1] + "\": " + e.getMessage());
                }
            }
        }
        // The destination is the source array.
        for (String in : new String[] {"QUJDREVGR0hJSktM", "QUJD\r\nREVG\r\nRw==", "QUJDREVGRw==x", "QUJDREVG*"}) {
            for (int kind : new int[] {0, 2}) {
                byte[] array = in.getBytes(StandardCharsets.ISO_8859_1);
                String result;
                try {
                    result = "wrote " + DECODERS[kind].decode(array, array);
                } catch (IllegalArgumentException e) {
                    result = e.getMessage();
                }
                System.out.println(NAMES[kind] + " in place \"" + visible(in) + "\": " + result + " "
                        + visible(new String(array, StandardCharsets.ISO_8859_1)));
            }
        }
    }
}
