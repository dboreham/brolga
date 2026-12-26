/*
 *  Copyright 2015 Alexey Andreev.
 *
 *  Licensed under the Apache License, Version 2.0 (the "License");
 *  you may not use this file except in compliance with the License.
 *  You may obtain a copy of the License at
 *
 *       http://www.apache.org/licenses/LICENSE-2.0
 *
 *  Unless required by applicable law or agreed to in writing, software
 *  distributed under the License is distributed on an "AS IS" BASIS,
 *  WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 *  See the License for the specific language governing permissions and
 *  limitations under the License.
 */
/*
 *  Changed by the brolgac project: renamed from TeaVM's TPrimality to java.math.Primality,
 *  and possibly edited since. classlib/imported.toml records the upstream file and commit.
 */
package java.math;

import java.security.SecureRandom;
import java.util.Arrays;
import java.util.Random;

/**
 * Provides primality probabilistic methods.
 */
class Primality {

    /** Just to denote that this class can't be instantiated. */
    private Primality() {
    }

    /** All prime numbers with bit length lesser than 10 bits. */
    private static final int[] primes = { 2, 3, 5, 7, 11, 13, 17, 19, 23, 29, 31, 37, 41, 43, 47, 53, 59, 61, 67, 71,
            73, 79, 83, 89, 97, 101, 103, 107, 109, 113, 127, 131, 137, 139, 149, 151, 157, 163, 167, 173, 179, 181,
            191, 193, 197, 199, 211, 223, 227, 229, 233, 239, 241, 251, 257, 263, 269, 271, 277, 281, 283, 293, 307,
            311, 313, 317, 331, 337, 347, 349, 353, 359, 367, 373, 379, 383, 389, 397, 401, 409, 419, 421, 431, 433,
            439, 443, 449, 457, 461, 463, 467, 479, 487, 491, 499, 503, 509, 521, 523, 541, 547, 557, 563, 569, 571,
            577, 587, 593, 599, 601, 607, 613, 617, 619, 631, 641, 643, 647, 653, 659, 661, 673, 677, 683, 691, 701,
            709, 719, 727, 733, 739, 743, 751, 757, 761, 769, 773, 787, 797, 809, 811, 821, 823, 827, 829, 839, 853,
            857, 859, 863, 877, 881, 883, 887, 907, 911, 919, 929, 937, 941, 947, 953, 967, 971, 977, 983, 991, 997,
            1009, 1013, 1019, 1021 };

    /** All {@code BigInteger} prime numbers with bit length lesser than 8 bits. */
    private static final BigInteger[] BIprimes = new BigInteger[primes.length];

    // Sorenson and Webster, "Strong pseudoprimes to twelve prime bases", Math. Comp. 86 (2017): below
    // 3317044064679887385961981, which is above 2^81, the first 13 primes as bases are exact.
    private static final int PROVEN_BITS = 81;
    private static final int PROVEN_BASES = 13;

    // A chance of error below 2^-512 is far below that of a hardware fault. The cap departs from the
    // documented bound above it, so that every certainty finishes.
    private static final int MAX_CERTAINTY = 512;

    /**
     * It encodes how many i-bit primes there are in the table for
     * {@code i=2,...,10}. For example {@code offsetPrimes[6]} says that from
     * index {@code 11} exists {@code 7} consecutive {@code 6}-bit prime numbers
     * in the array.
     */
    private static final int[][] offsetPrimes = { null, null, { 0, 2 }, { 2, 2 }, { 4, 2 }, { 6, 5 }, { 11, 7 },
            { 18, 13 }, { 31, 23 }, { 54, 43 }, { 97, 75 } };

    static {
        // To initialize the dual table of BigInteger primes
        for (int i = 0; i < primes.length; i++) {
            BIprimes[i] = BigInteger.valueOf(primes[i]);
        }
    }

    /**
     * It uses the sieve of Eratosthenes to discard several composite numbers in
     * some appropriate range (at the moment {@code [this, this + 1024]}). After
     * this process it applies the Miller-Rabin test to the numbers that were
     * not discarded in the sieve.
     *
     * @see TBigInteger#nextProbablePrime()
     * @see #millerRabin(TBigInteger, int)
     */
    static BigInteger nextProbablePrime(BigInteger n) {
        // PRE: n >= 0
        int i;
        int j;
        int gapSize = 1024; // for searching of the next probable prime number
        int[] modules = new int[primes.length];
        boolean[] isDivisible = new boolean[gapSize];
        BigInteger startPoint;
        BigInteger probPrime;
        // If n < "last prime of table" searches next prime in the table
        if ((n.numberLength == 1) && (n.digits[0] >= 0) && (n.digits[0] < primes[primes.length - 1])) {
            for (i = 0; n.digits[0] >= primes[i]; i++) {
                // do nothing
            }
            return BIprimes[i];
        }
        /*
         * Creates a "N" enough big to hold the next probable prime Note that: N
         * < "next prime" < 2*N
         */
        startPoint = new BigInteger(1, n.numberLength, new int[n.numberLength + 1]);
        System.arraycopy(n.digits, 0, startPoint.digits, 0, n.numberLength);
        // To fix N to the "next odd number"
        if (n.testBit(0)) {
            Elementary.inplaceAdd(startPoint, 2);
        } else {
            startPoint.digits[0] |= 1;
        }
        // The start is the caller's, so no bound for random candidates applies to these numbers.
        int rounds = worstCaseRounds(100);
        // To calculate modules: N mod p1, N mod p2, ... for first primes.
        for (i = 0; i < primes.length; i++) {
            modules[i] = Division.remainder(startPoint, primes[i]) - gapSize;
        }
        while (true) {
            // At this point, all numbers in the gap are initialized as
            // probably primes
            Arrays.fill(isDivisible, false);
            // To discard multiples of first primes
            for (i = 0; i < primes.length; i++) {
                modules[i] = (modules[i] + gapSize) % primes[i];
                j = (modules[i] == 0) ? 0 : (primes[i] - modules[i]);
                for (; j < gapSize; j += primes[i]) {
                    isDivisible[j] = true;
                }
            }
            // To execute Miller-Rabin for non-divisible numbers by all first
            // primes
            for (j = 0; j < gapSize; j++) {
                if (!isDivisible[j]) {
                    // brolgac: a sum, which has room for a carry past the start's top limb (BigNumberEdges).
                    probPrime = startPoint.add(BigInteger.valueOf(j));

                    if (millerRabin(probPrime, rounds)) {
                        return probPrime;
                    }
                }
            }
            Elementary.inplaceAdd(startPoint, gapSize);
        }
    }

    /**
     * A random number is generated until a probable prime number is found.
     *
     * @see TBigInteger#TBigInteger(int,int,Random)
     * @see TBigInteger#probablePrime(int,Random)
     * @see #isProbablePrime(TBigInteger, int)
     */
    static BigInteger consBigInteger(int bitLength, int certainty, Random rnd) {
        // PRE: bitLength >= 2;
        // For small numbers get a random prime from the prime table
        if (bitLength <= 10) {
            int[] rp = offsetPrimes[bitLength];
            return BIprimes[rp[0] + rnd.nextInt(rp[1])];
        }
        BigInteger n;
        do {
            // Uniform over the odd numbers of bitLength bits, drawn through rnd.nextBytes.
            n = new BigInteger(bitLength, rnd).setBit(bitLength - 1).setBit(0);
            // Uniformly random candidates, so randomCandidateRounds' bound applies (DLP 1993).
        } while (!test(n, certainty, true));
        return n;
    }

    /**
     * @see TBigInteger#isProbablePrime(int)
     * @see #millerRabin(TBigInteger, int)
     * @ar.org.fitc.ref Optimizations: "A. Menezes - Handbook of applied
     *                  Cryptography, Chapter 4".
     */
    static boolean isProbablePrime(BigInteger n, int certainty) {
        return test(n, certainty, false);
    }

    private static boolean test(BigInteger n, int certainty, boolean randomCandidate) {
        // PRE: n >= 0;
        if ((certainty <= 0) || ((n.numberLength == 1) && (n.digits[0] == 2))) {
            return true;
        }
        // To discard all even numbers
        if (!n.testBit(0)) {
            return false;
        }
        // To check if 'n' exists in the table (it fit in 10 bits)
        if (n.numberLength == 1 && (n.digits[0] & 0XFFFFFC00) == 0) {
            return Arrays.binarySearch(primes, n.digits[0]) >= 0;
        }
        // To check if 'n' is divisible by some prime of the table
        for (int i = 1; i < primes.length; i++) {
            if (Division.remainderArrayByInt(n.digits, n.numberLength, primes[i]) == 0) {
                return false;
            }
        }
        int capped = Math.min(certainty, MAX_CERTAINTY);
        int rounds = worstCaseRounds(capped);
        if (randomCandidate) {
            rounds = randomCandidateRounds(n.bitLength(), capped, rounds);
        }
        return millerRabin(n, rounds);
    }

    // Rabin, J. Number Theory 12 (1980): a composite passes a random base with probability at most
    // 1/4, so this many rounds leave at most 2^-certainty. certainty is positive.
    private static int worstCaseRounds(int certainty) {
        return (certainty >>> 1) + (certainty & 1);
    }

    // Damgard, Landrock and Pomerance, Math. Comp. 61 (1993), also Handbook of Applied Cryptography
    // fact 4.48 (i) and (ii): bounds on the base-2 logarithm of the chance that a random odd k-bit
    // number that passed t rounds is composite.
    private static int randomCandidateRounds(int k, int certainty, int worst) {
        double log2k = log2(k);
        if (2 * log2k + 4 - 2 * Math.sqrt(k) <= -certainty) {
            return 1;
        }
        for (int t = 2; t < worst && t <= k / 9; t++) {
            if (t == 2 && k < 88) {
                continue;
            }
            if (1.5 * log2k + t - 0.5 * log2(t) + 4 - 2 * Math.sqrt((double) t * k) <= -certainty) {
                return t;
            }
        }
        return worst;
    }

    private static double log2(int x) {
        return StrictMath.log(x) / StrictMath.log(2);
    }

    /**
     * The Miller-Rabin primality test.
     *
     * @param n
     *            the input number to be tested.
     * @param t
     *            the number of rounds with random bases; a number of at most PROVEN_BITS bits gets
     *            the proven fixed bases instead.
     * @return {@code false} if the number is definitely compose, otherwise
     *         {@code true} with probability {@code 1 - 4<sup>(-t)</sup>}.
     * @ar.org.fitc.ref "D. Knuth, The Art of Computer Programming Vo.2, Section
     *                  4.5.4., Algorithm P"
     */
    private static boolean millerRabin(BigInteger n, int t) {
        // PRE: n >= 0, t >= 0
        BigInteger x; // x := UNIFORM{2...n-1}
        BigInteger y; // y := x^(q * 2^j) mod n
        BigInteger nMinus1 = n.subtract(BigInteger.ONE); // n-1
        int bitLength = nMinus1.bitLength(); // ~ log2(n-1)
        // (q,k) such that: n-1 = q * 2^k and q is odd
        int k = nMinus1.getLowestSetBit();
        BigInteger q = nMinus1.shiftRight(k);
        boolean proven = n.bitLength() <= PROVEN_BITS;
        // Bases nobody can predict, from the kernel's random source.
        Random rnd = proven ? null : new SecureRandom();
        int rounds = proven ? PROVEN_BASES : t;

        for (int i = 0; i < rounds; i++) {
            if (proven) {
                x = BIprimes[i];
            } else {
                do {
                    x = new BigInteger(bitLength, rnd);
                } while ((x.compareTo(n) >= BigInteger.EQUALS) || (x.sign == 0) || x.isOne());
            }
            y = x.modPow(q, n);
            if (y.isOne() || y.equals(nMinus1)) {
                continue;
            }
            for (int j = 1; j < k; j++) {
                if (y.equals(nMinus1)) {
                    continue;
                }
                y = y.multiply(y).mod(n);
                if (y.isOne()) {
                    return false;
                }
            }
            if (!y.equals(nMinus1)) {
                return false;
            }
        }
        return true;
    }

}
