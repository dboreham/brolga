import static java.lang.foreign.ValueLayout.JAVA_FLOAT;

import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;

/**
 * The same particle update over a {@code float[]} and over a {@code MemorySegment}: 2048
 * particles of {@code {x, y, vx, vy}}, four reads and two writes each. The arguments are the mode,
 * the rounds of one run and the number of runs. The modes are {@code array}, {@code shared} and
 * {@code confined} ({@code get} and {@code set} in an arena of that kind), {@code indexed}
 * ({@code getAtIndex} and {@code setAtIndex}, confined) and {@code trying} (the loop written in the
 * block of the {@code try} that holds the confined arena). It prints a checksum, which is the same
 * in every mode, to standard output, and the best run's nanoseconds for a particle to standard
 * error.
 */
public class BenchSegment {
    static final int PARTICLES = 2048;
    static final float DT = 0.001f;

    static float x(int i) {
        return i % 101;
    }

    static float y(int i) {
        return i % 103;
    }

    static float vx(int i) {
        return i % 7 - 3;
    }

    static float vy(int i) {
        return i % 5 - 2;
    }

    static void fill(float[] a) {
        for (int i = 0; i < PARTICLES; i++) {
            a[4 * i] = x(i);
            a[4 * i + 1] = y(i);
            a[4 * i + 2] = vx(i);
            a[4 * i + 3] = vy(i);
        }
    }

    static void fill(MemorySegment s) {
        for (int i = 0; i < PARTICLES; i++) {
            s.setAtIndex(JAVA_FLOAT, 4 * i, x(i));
            s.setAtIndex(JAVA_FLOAT, 4 * i + 1, y(i));
            s.setAtIndex(JAVA_FLOAT, 4 * i + 2, vx(i));
            s.setAtIndex(JAVA_FLOAT, 4 * i + 3, vy(i));
        }
    }

    static void array(float[] a, int rounds) {
        for (int r = 0; r < rounds; r++) {
            for (int i = 0; i < PARTICLES; i++) {
                int p = 4 * i;
                float x = a[p];
                float y = a[p + 1];
                float vx = a[p + 2];
                float vy = a[p + 3];
                a[p] = x + vx * DT;
                a[p + 1] = y + vy * DT;
            }
        }
    }

    static void plain(MemorySegment s, int rounds) {
        for (int r = 0; r < rounds; r++) {
            for (int i = 0; i < PARTICLES; i++) {
                long p = i * 16L;
                float x = s.get(JAVA_FLOAT, p);
                float y = s.get(JAVA_FLOAT, p + 4);
                float vx = s.get(JAVA_FLOAT, p + 8);
                float vy = s.get(JAVA_FLOAT, p + 12);
                s.set(JAVA_FLOAT, p, x + vx * DT);
                s.set(JAVA_FLOAT, p + 4, y + vy * DT);
            }
        }
    }

    static void indexed(MemorySegment s, int rounds) {
        for (int r = 0; r < rounds; r++) {
            for (int i = 0; i < PARTICLES; i++) {
                long p = i * 4L;
                float x = s.getAtIndex(JAVA_FLOAT, p);
                float y = s.getAtIndex(JAVA_FLOAT, p + 1);
                float vx = s.getAtIndex(JAVA_FLOAT, p + 2);
                float vy = s.getAtIndex(JAVA_FLOAT, p + 3);
                s.setAtIndex(JAVA_FLOAT, p, x + vx * DT);
                s.setAtIndex(JAVA_FLOAT, p + 1, y + vy * DT);
            }
        }
    }

    static long checksum(float[] a) {
        long sum = 0;
        for (int i = 0; i < a.length; i++) {
            sum = 31 * sum + Float.floatToIntBits(a[i]);
        }
        return sum;
    }

    static long checksum(MemorySegment s) {
        long sum = 0;
        for (int i = 0; i < 4 * PARTICLES; i++) {
            sum = 31 * sum + Float.floatToIntBits(s.getAtIndex(JAVA_FLOAT, i));
        }
        return sum;
    }

    static long best = Long.MAX_VALUE;

    static void record(long start) {
        best = Math.min(best, System.nanoTime() - start);
    }

    static long inArray(int rounds, int runs) {
        float[] a = new float[4 * PARTICLES];
        fill(a);
        for (int run = 0; run < runs; run++) {
            long start = System.nanoTime();
            array(a, rounds);
            record(start);
        }
        return checksum(a);
    }

    static long inSegment(Arena arena, boolean atIndex, int rounds, int runs) {
        try (arena) {
            MemorySegment s = arena.allocate(JAVA_FLOAT, 4 * PARTICLES);
            fill(s);
            for (int run = 0; run < runs; run++) {
                long start = System.nanoTime();
                if (atIndex) {
                    indexed(s, rounds);
                } else {
                    plain(s, rounds);
                }
                record(start);
            }
            return checksum(s);
        }
    }

    static long trying(int rounds, int runs) {
        try (Arena arena = Arena.ofConfined()) {
            MemorySegment s = arena.allocate(JAVA_FLOAT, 4 * PARTICLES);
            fill(s);
            for (int run = 0; run < runs; run++) {
                long start = System.nanoTime();
                for (int r = 0; r < rounds; r++) {
                    for (int i = 0; i < PARTICLES; i++) {
                        long p = i * 16L;
                        float x = s.get(JAVA_FLOAT, p);
                        float y = s.get(JAVA_FLOAT, p + 4);
                        float vx = s.get(JAVA_FLOAT, p + 8);
                        float vy = s.get(JAVA_FLOAT, p + 12);
                        s.set(JAVA_FLOAT, p, x + vx * DT);
                        s.set(JAVA_FLOAT, p + 4, y + vy * DT);
                    }
                }
                record(start);
            }
            return checksum(s);
        }
    }

    public static void main(String[] args) {
        String mode = args[0];
        int rounds = Integer.parseInt(args[1]);
        int runs = Integer.parseInt(args[2]);
        long sum = switch (mode) {
            case "array" -> inArray(rounds, runs);
            case "shared" -> inSegment(Arena.ofShared(), false, rounds, runs);
            case "confined" -> inSegment(Arena.ofConfined(), false, rounds, runs);
            case "indexed" -> inSegment(Arena.ofConfined(), true, rounds, runs);
            case "trying" -> trying(rounds, runs);
            default -> throw new IllegalArgumentException(mode);
        };
        System.out.println(sum);
        System.err.println(mode + " " + (double) best / rounds / PARTICLES + " ns/particle");
    }
}
