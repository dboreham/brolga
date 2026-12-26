import java.nio.ByteBuffer;
import java.nio.LongBuffer;
import java.util.Arrays;
import java.util.BitSet;

/** java.util.BitSet: single bits, ranges across word boundaries, searches, set algebra, encodings. */
public class BitSets {
    interface Step {
        Object run() throws Exception;
    }

    static void show(String label, Step step) {
        try {
            Object result = step.run();
            if (result instanceof long[] l) {
                result = Arrays.toString(l);
            } else if (result instanceof byte[] b) {
                result = Arrays.toString(b);
            } else if (result instanceof int[] i) {
                result = Arrays.toString(i);
            }
            System.out.println(label + ": " + result);
        } catch (Exception e) {
            System.out.println(label + ": " + e.getClass().getName() + ": " + e.getMessage());
        }
    }

    /** Prints the class of what the call throws; the message of a NullPointerException is the JVM's. */
    static void refuses(String label, Runnable call) {
        try {
            call.run();
            System.out.println(label + ": returned");
        } catch (RuntimeException e) {
            System.out.println(label + ": " + e.getClass().getName());
        }
    }

    static BitSet of(int... bits) {
        BitSet s = new BitSet();
        for (int b : bits) {
            s.set(b);
        }
        return s;
    }

    public static void main(String[] args) {
        show("empty", () -> {
            BitSet s = new BitSet();
            return s + " " + s.length() + " " + s.size() + " " + s.cardinality() + " " + s.isEmpty() + " " + s.hashCode() + " " + s.nextSetBit(0) + " " + s.previousSetBit(5);
        });
        show("sized", () -> new BitSet(0).size() + " " + new BitSet(1).size() + " " + new BitSet(64).size() + " " + new BitSet(65).size() + " " + new BitSet(200).size());
        show("negative size", () -> new BitSet(-1));
        show("single bits", () -> {
            BitSet s = of(0, 63, 64, 127, 128, 1000);
            return s + " " + s.length() + " " + s.size() + " " + s.cardinality() + " " + s.get(63) + " " + s.get(62) + " " + s.get(5000) + " " + s.hashCode();
        });
        show("growth", () -> {
            BitSet s = new BitSet();
            StringBuilder sizes = new StringBuilder();
            for (int b : new int[] { 10, 64, 100, 129, 300, 700, 701, 5000 }) {
                s.set(b);
                sizes.append(s.size()).append(' ');
            }
            return sizes.toString().trim();
        });
        show("set false clear flip", () -> {
            BitSet s = of(1, 2, 3, 70);
            s.set(2, false);
            s.clear(70);
            s.flip(4);
            s.flip(1);
            s.clear(9999);
            return s + " " + s.length() + " " + s.size();
        });
        show("ranges", () -> {
            BitSet s = new BitSet();
            s.set(60, 70);
            String a = s.toString();
            s.clear(62, 66);
            String b = s.toString();
            s.flip(0, 130);
            String c = s.cardinality() + " " + s.length();
            s.set(5, 5);
            s.set(200, 260, true);
            s.set(210, 250, false);
            return a + " | " + b + " | " + c + " | " + s.get(200, 262) + " " + s.get(255, 270) + " " + s.get(0, 0);
        });
        show("word-aligned range", () -> {
            BitSet s = new BitSet();
            s.set(64, 128);
            s.flip(0, 64);
            return s.cardinality() + " " + s.length() + " " + s.get(0, 192).cardinality() + " " + s.nextClearBit(0) + " " + Arrays.toString(s.toLongArray());
        });
        show("get range keeps length", () -> {
            BitSet s = of(3, 100);
            BitSet r = s.get(2, 101);
            return r + " " + r.length() + " " + r.size();
        });
        show("searches", () -> {
            BitSet s = of(0, 5, 63, 64, 130);
            return s.nextSetBit(1) + " " + s.nextSetBit(64) + " " + s.nextSetBit(65) + " " + s.nextSetBit(131) + " " + s.nextClearBit(63) + " " + s.nextClearBit(500) + " "
                    + s.previousSetBit(129) + " " + s.previousSetBit(64) + " " + s.previousSetBit(-1) + " " + s.previousClearBit(64) + " " + s.previousClearBit(0) + " " + s.previousClearBit(-1)
                    + " " + s.previousSetBit(10000) + " " + s.previousClearBit(10000);
        });
        show("bitIndex negative", () -> new BitSet().get(-1));
        show("set negative", () -> {
            new BitSet().set(-3);
            return null;
        });
        show("clear negative", () -> {
            new BitSet().clear(-3);
            return null;
        });
        show("flip negative", () -> {
            new BitSet().flip(-3);
            return null;
        });
        show("range negative", () -> {
            new BitSet().set(-1, 4);
            return null;
        });
        show("range reversed", () -> {
            new BitSet().clear(5, 3);
            return null;
        });
        show("range negative to", () -> new BitSet().get(1, -2));
        show("nextSetBit negative", () -> new BitSet().nextSetBit(-1));
        show("nextClearBit negative", () -> new BitSet().nextClearBit(-1));
        show("previousSetBit -2", () -> new BitSet().previousSetBit(-2));
        show("previousClearBit -2", () -> new BitSet().previousClearBit(-2));
        show("algebra", () -> {
            BitSet a = of(1, 2, 3, 64, 200);
            BitSet b = of(2, 3, 4, 65, 300);
            BitSet and = (BitSet) a.clone();
            and.and(b);
            BitSet or = (BitSet) a.clone();
            or.or(b);
            BitSet xor = (BitSet) a.clone();
            xor.xor(b);
            BitSet andNot = (BitSet) a.clone();
            andNot.andNot(b);
            return and + " " + and.size() + " | " + or + " " + or.size() + " | " + xor + " | " + andNot + " " + andNot.size() + " | " + a.intersects(b) + " " + of(1).intersects(of(2));
        });
        show("algebra sizes", () -> {
            BitSet small = of(1);
            BitSet big = of(1, 500);
            BitSet x = (BitSet) small.clone();
            x.or(big);
            BitSet y = (BitSet) big.clone();
            y.and(small);
            BitSet z = (BitSet) big.clone();
            z.xor(big);
            return x.size() + " " + y + " " + y.size() + " " + z + " " + z.length() + " " + z.size() + " " + z.isEmpty();
        });
        show("self ops", () -> {
            BitSet a = of(1, 70);
            a.and(a);
            String s1 = a.toString();
            a.or(a);
            String s2 = a.toString();
            a.xor(a);
            return s1 + " " + s2 + " " + a;
        });
        show("equals hash clone", () -> {
            BitSet a = of(3, 64);
            BitSet b = new BitSet(1000);
            b.set(3);
            b.set(64);
            BitSet c = (BitSet) a.clone();
            c.set(5);
            return a.equals(b) + " " + (a.hashCode() == b.hashCode()) + " " + a.equals(c) + " " + a.equals("x") + " " + a.hashCode() + " " + a + " " + c + " " + c.size() + " " + b.size()
                    + " " + ((BitSet) b.clone()).size();
        });
        show("hash values", () -> of(0).hashCode() + " " + of(63).hashCode() + " " + of(64).hashCode() + " " + of(1, 100, 1000).hashCode());
        show("encodings", () -> {
            BitSet s = of(0, 7, 8, 63, 64, 70);
            return Arrays.toString(s.toLongArray()) + " " + Arrays.toString(s.toByteArray()) + " " + Arrays.toString(new BitSet().toByteArray()) + " " + Arrays.toString(of(9).toByteArray());
        });
        show("valueOf", () -> {
            BitSet a = BitSet.valueOf(new long[] { 5L, 0L, 0L });
            BitSet b = BitSet.valueOf(new byte[] { 1, (byte) 0x80, 0, 0 });
            BitSet c = BitSet.valueOf(new long[] { -1L, 1L << 63 });
            return a + " " + a.size() + " " + a.length() + " " + b + " " + b.size() + " " + c.cardinality() + " " + c.length() + " " + Arrays.toString(a.toLongArray());
        });
        show("valueOf buffers", () -> {
            ByteBuffer bb = ByteBuffer.wrap(new byte[] { 9, 1, 2, 0 });
            bb.position(1);
            LongBuffer lb = LongBuffer.wrap(new long[] { 7, 8, 0 });
            lb.position(1);
            BitSet x = BitSet.valueOf(bb);
            BitSet y = BitSet.valueOf(lb);
            return x + " " + bb.position() + " " + y + " " + lb.position();
        });
        show("stream", () -> Arrays.toString(of(3, 64, 900).stream().toArray()) + " " + of(1, 2).stream().count() + " " + new BitSet().stream().count());
        show("toString big", () -> {
            BitSet s = new BitSet();
            s.set(0, 20);
            s.set(64, 70);
            return s.toString();
        });
        for (BitSet receiver : new BitSet[] {new BitSet(), of(3)}) {
            String name = "null to " + receiver + " ";
            refuses(name + "and", () -> receiver.and(null));
            refuses(name + "or", () -> receiver.or(null));
            refuses(name + "xor", () -> receiver.xor(null));
            refuses(name + "andNot", () -> receiver.andNot(null));
            refuses(name + "intersects", () -> receiver.intersects(null));
            show(name + "equals", () -> receiver.equals(null));
        }
        show("clear all", () -> {
            BitSet s = of(5, 500);
            s.clear();
            return s + " " + s.length() + " " + s.size();
        });
    }
}
