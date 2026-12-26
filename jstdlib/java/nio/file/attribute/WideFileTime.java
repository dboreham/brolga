package java.nio.file.attribute;

import java.math.BigInteger;
import java.time.Instant;
import java.time.LocalDate;
import java.util.concurrent.TimeUnit;

/** Arithmetic for file times constructed with a TimeUnit, including dates outside Instant's range. */
final class WideFileTime implements FileTime.WideTime {
    private static final BigInteger NANOS_PER_SECOND = BigInteger.valueOf(1_000_000_000L);
    private static final long SECONDS_PER_DAY = 86_400;
    private static final long DAYS_PER_CYCLE = 146_097;
    private static final BigInteger LONG_MIN = BigInteger.valueOf(Long.MIN_VALUE);
    private static final BigInteger LONG_MAX = BigInteger.valueOf(Long.MAX_VALUE);

    private final BigInteger epochNanos;

    WideFileTime(long value, TimeUnit unit) {
        epochNanos = BigInteger.valueOf(value).multiply(BigInteger.valueOf(unit.toNanos(1)));
    }

    private static BigInteger nanos(Instant instant) {
        return BigInteger.valueOf(instant.getEpochSecond()).multiply(NANOS_PER_SECOND)
                .add(BigInteger.valueOf(instant.getNano()));
    }

    private static long convert(BigInteger nanos, TimeUnit unit) {
        BigInteger value = nanos.divide(BigInteger.valueOf(unit.toNanos(1)));
        if (value.compareTo(LONG_MIN) < 0) {
            return Long.MIN_VALUE;
        }
        if (value.compareTo(LONG_MAX) > 0) {
            return Long.MAX_VALUE;
        }
        return value.longValue();
    }

    @Override
    public long to(TimeUnit unit) {
        return convert(epochNanos, unit);
    }

    @Override
    public Instant toInstant() {
        BigInteger[] parts = epochNanos.divideAndRemainder(NANOS_PER_SECOND);
        if (parts[1].signum() < 0) {
            parts[0] = parts[0].subtract(BigInteger.ONE);
            parts[1] = parts[1].add(NANOS_PER_SECOND);
        }
        if (parts[0].compareTo(BigInteger.valueOf(Instant.MIN.getEpochSecond())) < 0) {
            return Instant.MIN;
        }
        if (parts[0].compareTo(BigInteger.valueOf(Instant.MAX.getEpochSecond())) > 0) {
            return Instant.MAX;
        }
        return Instant.ofEpochSecond(parts[0].longValue(), parts[1].longValue());
    }

    @Override
    public int compareToInstant(Instant other) {
        return Integer.signum(epochNanos.compareTo(nanos(other)));
    }

    @Override
    public int compareToWide(FileTime.WideTime other) {
        return Integer.signum(epochNanos.compareTo(((WideFileTime) other).epochNanos));
    }

    @Override
    public int hashCode() {
        return toInstant().hashCode();
    }

    @Override
    public String toString() {
        BigInteger[] parts = epochNanos.divideAndRemainder(NANOS_PER_SECOND);
        if (parts[1].signum() < 0) {
            parts[0] = parts[0].subtract(BigInteger.ONE);
            parts[1] = parts[1].add(NANOS_PER_SECOND);
        }
        // The JVM holds the seconds it prints at the ends of a long.
        long seconds = parts[0].max(LONG_MIN).min(LONG_MAX).longValue();
        int fraction = parts[1].intValue();
        long days = Math.floorDiv(seconds, SECONDS_PER_DAY);
        int second = (int) Math.floorMod(seconds, SECONDS_PER_DAY);
        // The calendar repeats every 400 years, so a date in one cycle has the month and day.
        LocalDate date = LocalDate.ofEpochDay(Math.floorMod(days, DAYS_PER_CYCLE));
        // The JVM prints the low 32 bits of a year, and has no year zero.
        int year = (int) (Math.floorDiv(days, DAYS_PER_CYCLE) * 400 + date.getYear());
        if (year <= 0) {
            year--;
        }

        StringBuilder out = new StringBuilder();
        if (year < 0) {
            out.append('-');
        }
        // At least four digits, as two pairs.
        appendTwo(out, Math.abs(year) / 100);
        appendTwo(out, Math.abs(year) % 100);
        appendTwo(out.append('-'), date.getMonthValue());
        appendTwo(out.append('-'), date.getDayOfMonth());
        appendTwo(out.append('T'), second / 3600);
        appendTwo(out.append(':'), second / 60 % 60);
        appendTwo(out.append(':'), second % 60);
        if (fraction > 0) {
            out.append('.');
            // Digit by digit, ending at the last one that is not zero.
            for (int place = 100_000_000; fraction > 0; place /= 10) {
                out.append((char) ('0' + fraction / place));
                fraction %= place;
            }
        }
        return out.append('Z').toString();
    }

    private static void appendTwo(StringBuilder out, int value) {
        if (value < 10) {
            out.append('0');
        }
        out.append(value);
    }
}
