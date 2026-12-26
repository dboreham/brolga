/*
 *  Copyright 2024 Jonathan Coates.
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
 *  Changed by the brolgac project: renamed from TeaVM's TFileTime to java.nio.file.attribute.FileTime,
 *  and possibly edited since. classlib/imported.toml records the upstream file and commit.
 */
package java.nio.file.attribute;

import java.time.Instant;
import java.util.Objects;
import java.util.concurrent.TimeUnit;

/** A file's time stamp, to the nanosecond. */
public final class FileTime implements Comparable<FileTime> {
    private final Instant instant;
    private final boolean readFromFile;
    private final boolean fromMillis;
    private final WideTime wide;

    private FileTime(Instant instant, boolean readFromFile, boolean fromMillis) {
        this.instant = instant;
        this.readFromFile = readFromFile;
        this.fromMillis = fromMillis;
        this.wide = null;
    }

    private FileTime(WideTime wide) {
        this.instant = wide.toInstant();
        this.readFromFile = true;
        this.fromMillis = false;
        this.wide = wide;
    }

    public static FileTime from(Instant instant) {
        return new FileTime(Objects.requireNonNull(instant, "instant"), false, false);
    }

    public static FileTime fromMillis(long value) {
        return new FileTime(Instant.ofEpochMilli(value), false, true);
    }

    public static FileTime from(long value, TimeUnit unit) {
        return new FileTime(new WideFileTime(value, Objects.requireNonNull(unit, "unit")));
    }

    /** A time stamp of a file, whose {@code toMillis} rounds toward zero as the JVM's does. */
    public static FileTime __jrtOfFile(long seconds, long nanos) {
        return new FileTime(Instant.ofEpochSecond(seconds, nanos), true, false);
    }

    /** Milliseconds since the epoch, held at the largest or smallest long when out of range. */
    public long toMillis() {
        try {
            long millis = instant.toEpochMilli();
            return readFromFile && millis < 0 && instant.getNano() % 1_000_000 != 0 ? millis + 1 : millis;
        } catch (ArithmeticException e) {
            return instant.getEpochSecond() < 0 ? Long.MIN_VALUE : Long.MAX_VALUE;
        }
    }

    public long to(TimeUnit unit) {
        Objects.requireNonNull(unit, "unit");
        if (wide != null) {
            return wide.to(unit);
        }
        if (fromMillis) {
            return unit.convert(instant.toEpochMilli(), TimeUnit.MILLISECONDS);
        }
        return convertInstant(instant, unit, readFromFile);
    }

    private static long convertInstant(Instant instant, TimeUnit unit, boolean roundTowardZero) {
        long seconds = instant.getEpochSecond();
        long nanos = instant.getNano();
        if (unit.compareTo(TimeUnit.SECONDS) >= 0) {
            // Before the epoch, the seconds of an instant with a fraction are one below the
            // value rounded toward zero.
            boolean up = roundTowardZero && seconds < 0 && nanos > 0;
            return unit.convert(up ? seconds + 1 : seconds, TimeUnit.SECONDS);
        }
        // Seconds that do not fit on their own saturate, whatever the fraction would add.
        long whole = unit.convert(seconds, TimeUnit.SECONDS);
        if (whole == Long.MIN_VALUE || whole == Long.MAX_VALUE) {
            return whole;
        }
        long step = unit.toNanos(1);
        long value = whole + nanos / step;
        if (value < whole) {
            return Long.MAX_VALUE;
        }
        return roundTowardZero && seconds < 0 && nanos % step != 0 ? value + 1 : value;
    }

    public Instant toInstant() {
        return instant;
    }

    @Override
    public int compareTo(FileTime o) {
        if (wide != null) {
            return o.wide != null ? wide.compareToWide(o.wide) : wide.compareToInstant(o.instant);
        }
        return o.wide != null ? -o.wide.compareToInstant(instant) : Integer.signum(instant.compareTo(o.instant));
    }

    @Override
    public boolean equals(Object obj) {
        return obj instanceof FileTime other && compareTo(other) == 0;
    }

    @Override
    public int hashCode() {
        return instant.hashCode();
    }

    /**
     * As {@code Instant} prints, except that the fraction drops its trailing zeros, a long year has
     * no plus sign, and there is no year zero: the year before 1 prints as -0001.
     */
    @Override
    public String toString() {
        if (wide != null) {
            return wide.toString();
        }
        String text = instant.toString();
        int afterYear = text.indexOf('T') - "-MM-dd".length();
        int year = Integer.parseInt(text.substring(0, afterYear));
        if (year <= 0) {
            year--;
        }
        int end = text.length() - 1;
        if (text.indexOf('.') >= 0) {
            while (text.charAt(end - 1) == '0') {
                end--;
            }
            if (text.charAt(end - 1) == '.') {
                end--;
            }
        }
        String digits = Integer.toString(Math.abs(year));
        while (digits.length() < 4) {
            digits = "0" + digits;
        }
        return (year < 0 ? "-" : "") + digits + text.substring(afterYear, end) + "Z";
    }

    interface WideTime {
        long to(TimeUnit unit);
        Instant toInstant();
        int compareToInstant(Instant other);
        int compareToWide(WideTime other);
        @Override
        int hashCode();
        @Override
        String toString();
    }
}
