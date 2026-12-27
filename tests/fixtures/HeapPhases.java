import java.util.ArrayList;

public class HeapPhases {
    static void phase(int length, long budget) {
        var phase = new ArrayList<byte[]>();
        for (long bytes = 0; bytes < budget; bytes += length + 16) {
            byte[] item = new byte[length];
            item[0] = (byte) phase.size();
            phase.add(item);
        }
        long sum = 0;
        for (byte[] item : phase) sum += item[0];
        System.out.println("length " + length + " objects " + phase.size() + " sum " + sum);
    }

    public static void main(String[] args) {
        String setting = System.getenv("HEAP_PHASE_BYTES");
        long budget = setting == null ? 40L << 20 : Long.parseLong(setting);
        for (int length : new int[] {8, 24, 40, 56, 112, 240, 496, 1000, 2000, 4000}) {
            phase(length, budget);
        }
    }
}
