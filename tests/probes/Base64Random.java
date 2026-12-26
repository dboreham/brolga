// Random short inputs over a small alphabet for the basic, URL and MIME decoders: for each, the
// result or the message, and every byte of the destination. Prints one hash per block of 1000
// inputs; with a block number as its argument, prints that block's inputs and outcomes. Compare the
// output of a compiled build with the JVM's.
//
// Run: java tests/probes/Base64Random.java [block]
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Base64;
import java.util.Random;

public class Base64Random {
    static final char[] ALPHABET = {'Q', 'U', 'J', 'D', 'R', '9', '+', '/', '-', '_', '=', '\n', '*', '\u00e9'};

    static String outcome(Base64.Decoder decoder, byte[] in, int before, int after) {
        byte[] input = Arrays.copyOfRange(in, before, in.length - after);
        byte[] dst = new byte[32];
        Arrays.fill(dst, (byte) '.');
        StringBuilder out = new StringBuilder();
        try {
            out.append(decoder.decode(input, dst));
        } catch (IllegalArgumentException e) {
            out.append(e.getMessage());
        }
        out.append(' ').append(Arrays.toString(dst)).append(' ');
        try {
            ByteBuffer result = decoder.decode(ByteBuffer.wrap(in, before, input.length));
            byte[] bytes = new byte[result.remaining()];
            result.get(bytes);
            out.append(Arrays.toString(bytes));
        } catch (IllegalArgumentException e) {
            out.append(e.getMessage());
        }
        return out.toString();
    }

    public static void main(String[] args) {
        Base64.Decoder[] decoders = {Base64.getDecoder(), Base64.getUrlDecoder(), Base64.getMimeDecoder()};
        int show = args.length > 0 ? Integer.parseInt(args[0]) : -1;
        Random random = new Random(20261224);
        for (int block = 0; block < 400; block++) {
            int hash = 0;
            for (int n = 0; n < 1000; n++) {
                int before = random.nextInt(3);
                int after = random.nextInt(3);
                byte[] in = new byte[before + random.nextInt(21) + after];
                // Mostly digits in half of the inputs, so that long runs of them occur.
                boolean digits = random.nextBoolean();
                for (int i = 0; i < in.length; i++) {
                    in[i] = (byte) ALPHABET[digits && random.nextInt(12) != 0 ? random.nextInt(6) : random.nextInt(ALPHABET.length)];
                }
                for (int kind = 0; kind < 3; kind++) {
                    String result = outcome(decoders[kind], in, before, after);
                    hash = 31 * hash + result.hashCode();
                    if (block == show) {
                        System.out.println(kind + " " + before + " " + after + " " + Arrays.toString(in) + " " + result);
                    }
                }
            }
            if (show < 0) {
                System.out.println("block " + block + ": " + hash);
            }
        }
    }
}
