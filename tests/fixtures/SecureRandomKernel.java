import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.util.Arrays;

/**
 * Prints what each method made of the kernel's bytes, in the order of the draws. A test fixes the
 * bytes the kernel gives and works the lines out from them, so this has no run on the JVM.
 */
public class SecureRandomKernel {
    public static void main(String[] args) throws Exception {
        System.out.println("start");
        SecureRandom r = new SecureRandom();
        byte[] bytes = new byte[17];
        r.nextBytes(bytes);
        System.out.println(Arrays.toString(bytes));
        System.out.println(r.nextInt());
        System.out.println(r.nextLong());
        System.out.println(r.nextBoolean());
        System.out.println(Float.floatToIntBits(r.nextFloat()));
        System.out.println(Double.doubleToLongBits(r.nextDouble()));
        System.out.println(r.nextInt(64));
        System.out.println(Arrays.toString(r.generateSeed(5)));
        System.out.println(Arrays.toString(SecureRandom.getSeed(3)));
        System.out.println(Arrays.toString(r.ints(2).toArray()));
        System.out.println(Double.doubleToLongBits(r.doubles(1).sum()));
        System.out.println(SecureRandom.getInstance("NativePRNGBlocking").nextInt());
        System.out.println(SecureRandom.getInstance("DRBG", "SUN").nextInt());
        SecureRandom seeded = new SecureRandom(new byte[] {1, 2, 3});
        seeded.setSeed(7L);
        System.out.println(seeded.nextInt());
        for (String name : new String[] {"SHA1PRNG", "sha1prng"}) {
            refused(() -> SecureRandom.getInstance(name));
            refused(() -> SecureRandom.getInstance(name, "SUN"));
        }
        r.nextGaussian();
        System.out.println("end");
    }

    interface Request {
        SecureRandom make() throws Exception;
    }

    static void refused(Request request) throws Exception {
        try {
            System.out.println(request.make());
        } catch (NoSuchAlgorithmException e) {
            System.out.println(e.getMessage());
        }
    }
}
