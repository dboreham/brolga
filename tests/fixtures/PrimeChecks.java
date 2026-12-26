import java.math.BigInteger;
import java.util.Random;

/**
 * isProbablePrime, nextProbablePrime and probablePrime on composites built to pass fixed bases, on
 * primes of 64 to 2,203 bits, on random numbers and on the small and negative cases.
 */
public class PrimeChecks {
    static final BigInteger ONE = BigInteger.ONE;

    /** The strong probable prime test for one base. */
    static boolean strong(BigInteger n, int base) {
        BigInteger m = n.subtract(ONE);
        int k = m.getLowestSetBit();
        BigInteger y = BigInteger.valueOf(base).modPow(m.shiftRight(k), n);
        if (y.equals(ONE) || y.equals(m)) {
            return true;
        }
        for (int j = 1; j < k; j++) {
            y = y.multiply(y).mod(n);
            if (y.equals(m)) {
                return true;
            }
        }
        return false;
    }

    /** The first prime base up to 200 that shows n composite, or 0. */
    static int firstWitness(BigInteger n) {
        for (int base = 2; base < 200; base++) {
            if (BigInteger.valueOf(base).isProbablePrime(100) && !strong(n, base)) {
                return base;
            }
        }
        return 0;
    }

    static void composite(String name, BigInteger n) {
        System.out.println(name + " bits " + n.bitLength() + " first witness " + firstWitness(n)
                + " prime " + n.isProbablePrime(80) + " " + n.isProbablePrime(100) + " " + n.negate().isProbablePrime(128));
        System.out.println(name + " next " + n.subtract(BigInteger.TWO).nextProbablePrime().subtract(n));
    }

    /**
     * Arnault, "Constructing Carmichael numbers which are strong pseudoprimes to several bases",
     * J. Symbolic Computation 20 (1995): p1 (313 (p1 - 1) + 1) (353 (p1 - 1) + 1), here with p1
     * chosen for the prime bases up to 101.
     */
    static BigInteger arnault() {
        BigInteger p1 = new BigInteger("223974474217780421055744228056844427812164549723464953533383926178212298638321531229702537"
            + "1641832946523");
        BigInteger m = p1.subtract(ONE);
        BigInteger p2 = m.multiply(BigInteger.valueOf(313)).add(ONE);
        BigInteger p3 = m.multiply(BigInteger.valueOf(353)).add(ONE);
        return p1.multiply(p2).multiply(p3);
    }

    /** Chernick's Carmichael numbers (6k + 1) (12k + 1) (18k + 1), all three factors prime. */
    static BigInteger chernick(int shift, long offset) {
        BigInteger k = ONE.shiftLeft(shift).add(BigInteger.valueOf(offset));
        BigInteger n = ONE;
        for (int factor : new int[] {6, 12, 18}) {
            n = n.multiply(k.multiply(BigInteger.valueOf(factor)).add(ONE));
        }
        return n;
    }

    /** Overrides only nextBytes, and notes that it was asked. */
    static final class OnlyBytes extends Random {
        boolean asked;

        OnlyBytes() {
            super(11);
        }

        @Override
        public void nextBytes(byte[] bytes) {
            asked = true;
            super.nextBytes(bytes);
        }
    }

    public static void main(String[] args) {
        for (long v : new long[] {-1031, -1024, -9, -4, -3, -2, -1, 0, 1, 2, 3, 4, 9, 1021, 1024, 1031, 1048573, 1048575}) {
            BigInteger n = BigInteger.valueOf(v);
            System.out.println(v + " " + n.isProbablePrime(Integer.MIN_VALUE) + " " + n.isProbablePrime(0) + " "
                    + n.isProbablePrime(80) + " " + n.isProbablePrime(100) + " " + n.isProbablePrime(Integer.MAX_VALUE));
        }
        for (int v : new int[] {561, 1105, 1729, 2465, 2821, 6601, 8911, 1373653, 25326001}) {
            System.out.println("carmichael or pseudoprime " + v + " " + BigInteger.valueOf(v).isProbablePrime(100));
        }
        // The smallest strong pseudoprimes to the first 12 and 13 prime bases (Sorenson and Webster,
        // Math. Comp. 86, 2017), on the two sides of the size where fixed bases stop.
        composite("psi12", new BigInteger("318665857834031151167461"));
        composite("psi13", new BigInteger("3317044064679887385961981"));
        composite("arnault", arnault());
        composite("chernick small", chernick(70, 722L));
        composite("chernick large", chernick(330, 982791L));

        // p (2p - 1) with p = 3 mod 4 passes a random base one time in four, so 200 calls show a
        // round count that does not follow the certainty.
        BigInteger p = new BigInteger("583083792632130547071186691345926946805041667960960334116997387997208512694342090585795576"
            + "587993648505934303098831974480132398747650464324286203185904047260977312559674018517521926"
            + "919491556380370710941983317187307475504827700640414360292254613379558785215938568879634308"
            + "9757606486191");
        BigInteger semiprime = p.multiply(p.shiftLeft(1).subtract(ONE));
        int accepted = 0;
        for (int i = 0; i < 200; i++) {
            if (semiprime.isProbablePrime(100)) {
                accepted++;
            }
        }
        System.out.println("semiprime bits " + semiprime.bitLength() + " accepted " + accepted);

        for (int exponent : new int[] {89, 107, 127, 521, 607, 1279, 2203}) {
            BigInteger mersenne = ONE.shiftLeft(exponent).subtract(ONE);
            System.out.println("mersenne " + exponent + " " + mersenne.isProbablePrime(100));
        }
        String[] primes = {
            "12482499760930505417",
            "774369352197166669610880067309612845137033271953070809537583049130419097981100419978003969"
            + "8191210125618983903787768939760326297420948220092614760385207073",
            "139042103213791301787250725289620856253197421042484486527144265973363683080572553592570687"
            + "524907414074732364254673460568582517470491725235876596007666125393723165449589581991218863"
            + "377819004984402793024078529450634986095061391082360388865762181207032103275570625540932487"
            + "537247748244486980840185511869147313411",
            "185703930208874825648454771821266570241776329336098825320513409841964429612446730460887038"
            + "554113067891212243320095459061561563828132612326922020256251769058645946088622672980522434"
            + "455019034900523899341203375413070761492388203790170256826218649364745427839287968620453177"
            + "346735784675690648892281937422327698049155032869226470357739585548778273591954231198849616"
            + "583436313517591133443460581586122282783634502401021080081202952363626259989097697748383659"
            + "313672168234895387983773457961023235419716271739813627272138610603302368614213590578554918"
            + "88177200222430048857562298491914412255833443702707954761293440507285421567969"};
        for (String text : primes) {
            BigInteger prime = new BigInteger(text);
            System.out.println("prime bits " + prime.bitLength() + " " + prime.isProbablePrime(1) + " "
                    + prime.isProbablePrime(100) + " times 3 " + prime.multiply(BigInteger.valueOf(3)).isProbablePrime(100)
                    + " squared " + prime.multiply(prime).isProbablePrime(100));
        }

        for (int bits : new int[] {16, 64, 80, 81, 82, 96, 200, 512}) {
            Random r = new Random(bits);
            StringBuilder found = new StringBuilder("random " + bits + ":");
            for (int i = 0; i < 300; i++) {
                if (new BigInteger(bits, r).setBit(0).isProbablePrime(64)) {
                    found.append(' ').append(i);
                }
            }
            System.out.println(found);
        }
        for (int bits : new int[] {2, 10, 11, 32, 64, 81, 82, 128, 521}) {
            BigInteger from = new BigInteger(bits, new Random(bits + 1));
            System.out.println("after " + from + " comes " + from.nextProbablePrime());
        }
        for (int shift : new int[] {31, 32, 64, 96}) {
            BigInteger from = ONE.shiftLeft(shift).subtract(ONE);
            System.out.println("after 2^" + shift + " - 1 comes " + from.nextProbablePrime());
        }

        // Which prime comes out of a seed is not specified, so only its size and primality show.
        for (int bits : new int[] {2, 3, 10, 11, 31, 32, 33, 64, 81, 82, 256, 1024}) {
            BigInteger a = BigInteger.probablePrime(bits, new Random(bits));
            BigInteger b = new BigInteger(bits, 90, new Random(bits + 1));
            System.out.println("made " + bits + " " + a.bitLength() + " " + a.isProbablePrime(100) + " "
                    + b.bitLength() + " " + b.isProbablePrime(90)
                    + " low certainty " + new BigInteger(bits, 0, new Random(2)).bitLength()
                    + " " + new BigInteger(bits, 1, new Random(3)).bitLength());
        }
        // The largest prime of 128 bits, and the number two below it.
        BigInteger wide = ONE.shiftLeft(128).subtract(BigInteger.valueOf(159));
        System.out.println("prime bits " + wide.bitLength() + " at most certainty " + wide.isProbablePrime(Integer.MAX_VALUE)
                + " " + wide.subtract(BigInteger.TWO).isProbablePrime(Integer.MAX_VALUE));
        for (int bits : new int[] {11, 64, 128, 521}) {
            OnlyBytes first = new OnlyBytes();
            BigInteger a = BigInteger.probablePrime(bits, first);
            OnlyBytes second = new OnlyBytes();
            BigInteger b = new BigInteger(bits, Integer.MAX_VALUE, second);
            System.out.println("from bytes " + bits + " " + first.asked + " " + a.bitLength() + " " + a.testBit(0) + " "
                    + second.asked + " " + b.bitLength() + " " + b.isProbablePrime(100));
        }
        for (int bits : new int[] {-1, 0, 1}) {
            try {
                BigInteger.probablePrime(bits, new Random(1));
            } catch (ArithmeticException e) {
                System.out.println("probablePrime " + bits + " ArithmeticException");
            }
        }
    }
}
