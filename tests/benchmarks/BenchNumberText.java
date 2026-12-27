/**
 * Integers written as text. The arguments are the mode, {@code append}, {@code longappend},
 * {@code buffer}, {@code insert}, {@code string}, {@code longstring}, {@code concat} or {@code longconcat}, the number of
 * decimal digits and the number of values written. It prints the total length written.
 */
public class BenchNumberText {
    public static void main(String[] args) {
        String mode = args[0];
        int digits = Integer.parseInt(args[1]);
        int count = Integer.parseInt(args[2]);
        long low = 1;
        for (int i = 1; i < digits; i++) {
            low *= 10;
        }
        // 4096 values spread over the numbers of that many digits, as far as an int or long reaches.
        long[] values = new long[4096];
        for (int i = 0; i < values.length; i++) {
            values[i] = low + (i * 0x9E3779B97F4A7C15L >>> 1) % (digits < 19 ? low * 9 : low);
        }
        System.out.println(run(mode, values, count));
    }

    static long run(String mode, long[] values, int count) {
        // The mode is chosen once a pass, so that no value pays for comparing strings.
        StringBuilder builder = new StringBuilder();
        StringBuffer buffer = new StringBuffer();
        long total = 0;
        for (int done = 0; done < count; done += values.length) {
            builder.setLength(0);
            buffer.setLength(0);
            switch (mode) {
                case "append" -> {
                    for (long value : values) {
                        builder.append((int) value);
                    }
                }
                case "longappend" -> {
                    for (long value : values) {
                        builder.append(value);
                    }
                }
                case "buffer" -> {
                    for (long value : values) {
                        buffer.append((int) value);
                    }
                }
                case "insert" -> {
                    for (long value : values) {
                        builder.insert(builder.length(), (int) value);
                    }
                }
                case "string" -> {
                    for (long value : values) {
                        total += Integer.toString((int) value).length();
                    }
                }
                case "longstring" -> {
                    for (long value : values) {
                        total += Long.toString(value).length();
                    }
                }
                case "concat" -> {
                    for (long value : values) {
                        total += ("k" + (int) value).length();
                    }
                }
                case "longconcat" -> {
                    for (long value : values) {
                        total += ("k" + value).length();
                    }
                }
                default -> throw new IllegalArgumentException(mode);
            }
            total += builder.length() + buffer.length();
        }
        return total;
    }
}
