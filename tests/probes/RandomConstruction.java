import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.ObjectOutputStream;
import java.util.Random;
import java.util.random.RandomGenerator;

/** What making a Random calls: the public constructors on a subclass, and Random.from on its argument. */
public class RandomConstruction {
    static final StringBuilder LOG = new StringBuilder();

    static class Seeded extends Random {
        Seeded() { super(); }
        Seeded(long seed) { super(seed); }
        @Override public void setSeed(long seed) { LOG.append("setSeed "); super.setSeed(seed); }
        @Override protected int next(int bits) { LOG.append("next "); return super.next(bits); }
    }

    /** Refuses every call a constructor could make of it. */
    static final class Refusing implements RandomGenerator {
        RuntimeException no(String name) { LOG.append(name).append(' '); return new IllegalStateException(name); }
        @Override public long nextLong() { throw no("nextLong"); }
        @Override public int nextInt() { throw no("nextInt"); }
        @Override public boolean isDeprecated() { throw no("isDeprecated"); }
        @Override public int hashCode() { throw no("hashCode"); }
        @Override public boolean equals(Object other) { throw no("equals"); }
        @Override public String toString() { throw no("toString"); }
    }

    public static void main(String[] args) throws IOException {
        new Seeded();
        System.out.println("Random() : " + LOG);
        LOG.setLength(0);
        new Seeded(7);
        System.out.println("Random(long) : " + LOG);
        LOG.setLength(0);
        Random made = Random.from(new Refusing());
        System.out.println("from : made " + (made != null) + " : " + LOG);
        try (ObjectOutputStream out = new ObjectOutputStream(new ByteArrayOutputStream())) {
            out.writeObject(made);
            System.out.println("serialized");
        } catch (IOException | RuntimeException e) {
            System.out.println("serialize: " + e.getClass().getName());
        }
    }
}
