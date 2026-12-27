/*
 *  Copyright 2020 Alexey Andreev.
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
 *  Changed by the brolgac project: renamed from TeaVM's org.threeten.bp.format.DateTimeBuilder to java.time.format.DateTimeBuilder,
 *  and possibly edited since. classlib/imported.toml records the upstream file and commit.
 */
/*
 * Copyright (c) 2007-present, Stephen Colebourne & Michael Nascimento Santos
 *
 * All rights reserved.
 *
 * Redistribution and use in source and binary forms, with or without
 * modification, are permitted provided that the following conditions are met:
 *
 *  * Redistributions of source code must retain the above copyright notice,
 *    this list of conditions and the following disclaimer.
 *
 *  * Redistributions in binary form must reproduce the above copyright notice,
 *    this list of conditions and the following disclaimer in the documentation
 *    and/or other materials provided with the distribution.
 *
 *  * Neither the name of JSR-310 nor the names of its contributors
 *    may be used to endorse or promote products derived from this software
 *    without specific prior written permission.
 *
 * THIS SOFTWARE IS PROVIDED BY THE COPYRIGHT HOLDERS AND CONTRIBUTORS
 * "AS IS" AND ANY EXPRESS OR IMPLIED WARRANTIES, INCLUDING, BUT NOT
 * LIMITED TO, THE IMPLIED WARRANTIES OF MERCHANTABILITY AND FITNESS FOR
 * A PARTICULAR PURPOSE ARE DISCLAIMED. IN NO EVENT SHALL THE COPYRIGHT OWNER OR
 * CONTRIBUTORS BE LIABLE FOR ANY DIRECT, INDIRECT, INCIDENTAL, SPECIAL,
 * EXEMPLARY, OR CONSEQUENTIAL DAMAGES (INCLUDING, BUT NOT LIMITED TO,
 * PROCUREMENT OF SUBSTITUTE GOODS OR SERVICES; LOSS OF USE, DATA, OR
 * PROFITS; OR BUSINESS INTERRUPTION) HOWEVER CAUSED AND ON ANY THEORY OF
 * LIABILITY, WHETHER IN CONTRACT, STRICT LIABILITY, OR TORT (INCLUDING
 * NEGLIGENCE OR OTHERWISE) ARISING IN ANY WAY OUT OF THE USE OF THIS
 * SOFTWARE, EVEN IF ADVISED OF THE POSSIBILITY OF SUCH DAMAGE.
 */
package java.time.format;

import static java.time.temporal.ChronoField.AMPM_OF_DAY;
import static java.time.temporal.ChronoField.CLOCK_HOUR_OF_AMPM;
import static java.time.temporal.ChronoField.CLOCK_HOUR_OF_DAY;
import static java.time.temporal.ChronoField.EPOCH_DAY;
import static java.time.temporal.ChronoField.HOUR_OF_AMPM;
import static java.time.temporal.ChronoField.HOUR_OF_DAY;
import static java.time.temporal.ChronoField.INSTANT_SECONDS;
import static java.time.temporal.ChronoField.MICRO_OF_DAY;
import static java.time.temporal.ChronoField.MICRO_OF_SECOND;
import static java.time.temporal.ChronoField.MILLI_OF_DAY;
import static java.time.temporal.ChronoField.MILLI_OF_SECOND;
import static java.time.temporal.ChronoField.MINUTE_OF_DAY;
import static java.time.temporal.ChronoField.MINUTE_OF_HOUR;
import static java.time.temporal.ChronoField.NANO_OF_DAY;
import static java.time.temporal.ChronoField.NANO_OF_SECOND;
import static java.time.temporal.ChronoField.OFFSET_SECONDS;
import static java.time.temporal.ChronoField.SECOND_OF_DAY;
import static java.time.temporal.ChronoField.SECOND_OF_MINUTE;
import java.util.HashMap;
import java.util.Iterator;
import java.util.Map;
import java.util.Map.Entry;
import java.util.Objects;
import java.util.Set;
import java.time.DateTimeException;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.Period;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.chrono.ChronoLocalDate;
import java.time.chrono.ChronoLocalDateTime;
import java.time.chrono.ChronoZonedDateTime;
import java.time.chrono.Chronology;
import java.time.temporal.ChronoField;
import java.time.temporal.TemporalAccessor;
import java.time.temporal.TemporalField;
import java.time.temporal.TemporalQueries;
import java.time.temporal.TemporalQuery;
import java.time.temporal.UnsupportedTemporalTypeException;

/**
 * Builder that can holds date and time fields and related date and time objects.
 * <p>
 * The builder is used to hold onto different elements of date and time.
 * It is designed as two separate maps:
 * <p><ul>
 * <li>from {@link TemporalField} to {@code long} value, where the value may be
 * outside the valid range for the field
 * <li>from {@code Class} to {@link TemporalAccessor}, holding larger scale objects
 * like {@code LocalDateTime}.
 * </ul><p>
 *
 * <h3>Specification for implementors</h3>
 * This class is mutable and not thread-safe.
 * It should only be used from a single thread.
 */
class DateTimeBuilder
        implements TemporalAccessor, Cloneable {

    /**
     * The map of other fields.
     */
    final Map<TemporalField, Long> fieldValues = new HashMap<>();
    /**
     * The chronology.
     */
    Chronology chrono;
    /**
     * The zone.
     */
    ZoneId zone;
    /**
     * What the zone was parsed from: 0 a standard name, 1 a daylight name, 2 a generic name, and
     * -1 anything else.
     */
    int zoneNameKind = -1;
    /**
     * The date.
     */
    ChronoLocalDate date;
    /**
     * The time.
     */
    LocalTime time;
    /**
     * The leap second flag.
     */
    boolean leapSecond;
    /**
     * The excess days.
     */
    Period excessDays;
    /**
     * The parsed day period such as "in the afternoon", or null.
     */
    DayPeriod dayPeriod;
    /** Whether the day period went into the hour of day with an hour of AM/PM, so it needs no check. */
    private boolean dayPeriodCombined;

    //-----------------------------------------------------------------------
    /**
     * Creates an empty instance of the builder.
     */
    public DateTimeBuilder() {
    }

    //-----------------------------------------------------------------------
    private Long getFieldValue0(TemporalField field) {
        return fieldValues.get(field);
    }

    /** Adds a value that merging the source field gave, which must agree with any value already there. */
    private DateTimeBuilder addFieldValue(TemporalField source, TemporalField field, long value) {
        Long old = getFieldValue0(field);  // check first for better error message
        if (old != null && old != value) {
            throw conflict(source, field, old, value);
        }
        return putFieldValue0(field, value);
    }

    private static DateTimeException conflict(TemporalField source, TemporalField field, long old, long value) {
        return new DateTimeException("Conflict found: " + field + " " + old + " differs from " + field + " "
                + value + " while resolving  " + source);
    }

    private DateTimeBuilder putFieldValue0(TemporalField field, long value) {
        fieldValues.put(field, value);
        return this;
    }

    //-----------------------------------------------------------------------
    void addObject(ChronoLocalDate date) {
        this.date = date;
    }

    void addObject(LocalTime time) {
        this.time = time;
    }

    //-----------------------------------------------------------------------
    /**
     * Resolves the builder, evaluating the date and time.
     * <p>
     * This examines the contents of the builder and resolves it to produce the best
     * available date and time, throwing an exception if a problem occurs.
     * Calling this method changes the state of the builder.
     *
     * @param resolverStyle how to resolve
     * @return {@code this}, for method chaining
     */
    public DateTimeBuilder resolve(ResolverStyle resolverStyle, Set<TemporalField> resolverFields) {
        if (resolverFields != null) {
            fieldValues.keySet().retainAll(resolverFields);
        }
        // handle standard fields
        mergeInstantFields();
        mergeDate(resolverStyle);
        mergeTime(resolverStyle);
        if (resolveFields(resolverStyle)) {
            mergeInstantFields();
            mergeDate(resolverStyle);
            mergeTime(resolverStyle);
        }
        resolveDayPeriodTime(resolverStyle);
        resolveTimeInferZeroes(resolverStyle);
        crossCheck();
        if (excessDays != null && !excessDays.isZero() && date != null && time != null) {
            date = date.plus(excessDays);
            excessDays = Period.ZERO;
        }
        if (dayPeriod != null && !dayPeriodCombined && time != null && resolverStyle != ResolverStyle.LENIENT
                && !dayPeriod.includes(time.getHour() * 60 + time.getMinute())) {
            throw new DateTimeException("Conflict found: Resolved time " + time + " conflicts with " + dayPeriod);
        }
        resolveFractional();
        resolveInstant();
        return this;
    }

    private boolean resolveFields(ResolverStyle resolverStyle) {
        int changes = 0;
        outer:
        while (changes < 100) {
            for (Map.Entry<TemporalField, Long> entry : fieldValues.entrySet()) {
                TemporalField targetField = entry.getKey();
                TemporalAccessor resolvedObject = targetField.resolve(fieldValues, this, resolverStyle);
                if (resolvedObject != null) {
                    if (resolvedObject instanceof ChronoZonedDateTime) {
                        ChronoZonedDateTime<?> czdt = (ChronoZonedDateTime<?>) resolvedObject;
                        if (zone == null) {
                            zone = czdt.getZone();
                        } else if (!zone.equals(czdt.getZone())) {
                            throw new DateTimeException("ChronoZonedDateTime must use the effective parsed zone: "
                                    + zone);
                        }
                        resolvedObject = czdt.toLocalDateTime();
                    }
                    if (resolvedObject instanceof ChronoLocalDate) {
                        resolveMakeChanges(targetField, (ChronoLocalDate) resolvedObject);
                        changes++;
                        continue outer;  // have to restart to avoid concurrent modification
                    }
                    if (resolvedObject instanceof LocalTime) {
                        resolveMakeChanges(targetField, (LocalTime) resolvedObject);
                        changes++;
                        continue outer;  // have to restart to avoid concurrent modification
                    }
                    if (resolvedObject instanceof ChronoLocalDateTime<?>) {
                        ChronoLocalDateTime<?> cldt = (ChronoLocalDateTime<?>) resolvedObject;
                        resolveMakeChanges(targetField, cldt.toLocalDate());
                        resolveMakeChanges(targetField, cldt.toLocalTime());
                        changes++;
                        continue outer;  // have to restart to avoid concurrent modification
                    }
                    throw new DateTimeException("Unknown type: " + resolvedObject.getClass().getName());
                } else if (!fieldValues.containsKey(targetField)) {
                    changes++;
                    continue outer;  // have to restart to avoid concurrent modification
                }
            }
            break;
        }
        if (changes == 100) {
            throw new DateTimeException("Badly written field");
        }
        return changes > 0;
    }

    private void resolveMakeChanges(TemporalField targetField, ChronoLocalDate date) {
        if (!chrono.equals(date.getChronology())) {
            throw new DateTimeException("ChronoLocalDate must use the effective parsed chronology: " + chrono);
        }
        long epochDay = date.toEpochDay();
        Long old = fieldValues.put(ChronoField.EPOCH_DAY, epochDay);
        if (old != null && old != epochDay) {
            throw new DateTimeException("Conflict found: " + LocalDate.ofEpochDay(old)
                    + " differs from " + LocalDate.ofEpochDay(epochDay)
                    + " while resolving  " + targetField);
        }
    }

    private void resolveMakeChanges(TemporalField targetField, LocalTime time) {
        long nanOfDay = time.toNanoOfDay();
        Long old = fieldValues.put(ChronoField.NANO_OF_DAY, nanOfDay);
        if (old != null && old != nanOfDay) {
            throw new DateTimeException("Conflict found: " + LocalTime.ofNanoOfDay(old)
                    + " differs from " + time
                    + " while resolving  " + targetField);
        }
    }

    private void mergeDate(ResolverStyle resolverStyle) {
        checkDate(chrono.resolveDate(fieldValues, resolverStyle));
    }

    private void checkDate(ChronoLocalDate date) {
        if (date != null) {
            // An instant with a zone gives a date before the date fields do.
            if (this.date != null && !this.date.equals(date)) {
                throw new DateTimeException("Conflict found: Fields resolved to two different dates: "
                        + this.date + " " + date);
            }
            addObject(date);
            for (TemporalField field : fieldValues.keySet()) {
                if (field instanceof ChronoField) {
                    if (field.isDateBased()) {
                        long val1;
                        try {
                            val1 = date.getLong(field);
                        } catch (DateTimeException ex) {
                            continue;
                        }
                        Long val2 = fieldValues.get(field);
                        if (val1 != val2) {
                            throw new DateTimeException("Conflict found: Field " + field + " " + val1
                                    + " differs from " + field + " " + val2 + " derived from " + date);
                        }
                    }
                }
            }
        }
    }

    /**
     * Turns the parsed time fields into the fields a time is built from. The order decides which
     * fault a text with several is reported for, and is the JVM's by probe.
     */
    private void mergeTime(ResolverStyle resolverStyle) {
        boolean lenient = resolverStyle == ResolverStyle.LENIENT;
        mergeClockHour(resolverStyle, CLOCK_HOUR_OF_DAY, HOUR_OF_DAY, 24);
        mergeClockHour(resolverStyle, CLOCK_HOUR_OF_AMPM, HOUR_OF_AMPM, 12);
        mergeHalfDay(lenient);
        splitCountsOfDay(lenient);
        mergeFractionsIntoNanos(lenient);
        mergeDayPeriodHour(lenient);
        mergeFractionsWithoutNanos();
        if (!lenient) {
            checkUnusedTimeFields();
        }
    }

    /** A clock hour ends on {@code last} where the hour field starts at zero. A smart parse takes 0 too. */
    private void mergeClockHour(ResolverStyle resolverStyle, ChronoField clock, ChronoField hour, int last) {
        Long value = fieldValues.remove(clock);
        if (value == null) {
            return;
        }
        if (resolverStyle == ResolverStyle.STRICT || resolverStyle == ResolverStyle.SMART && value != 0) {
            clock.checkValidValue(value);
        }
        addFieldValue(clock, hour, value == last ? 0 : value);
    }

    private long takeField(ChronoField field, boolean lenient) {
        long value = fieldValues.remove(field);
        if (!lenient) {
            field.checkValidValue(value);
        }
        return value;
    }

    private void checkField(ChronoField field) {
        Long value = fieldValues.get(field);
        if (value != null) {
            field.checkValidValue(value);
        }
    }

    /** AM/PM and the hour within it make the hour of the day. */
    private void mergeHalfDay(boolean lenient) {
        if (fieldValues.containsKey(AMPM_OF_DAY) && fieldValues.containsKey(HOUR_OF_AMPM)) {
            long half = takeField(AMPM_OF_DAY, lenient);
            long hour = takeField(HOUR_OF_AMPM, lenient);
            addFieldValue(AMPM_OF_DAY, HOUR_OF_DAY, Math.addExact(Math.multiplyExact(half, 12), hour));
        }
    }

    /** Splits each field that counts from midnight. A negative count gives negative parts. */
    private void splitCountsOfDay(boolean lenient) {
        if (fieldValues.containsKey(NANO_OF_DAY)) {
            long nanos = takeField(NANO_OF_DAY, lenient);
            splitSeconds(NANO_OF_DAY, nanos / 1_000_000_000);
            addFieldValue(NANO_OF_DAY, NANO_OF_SECOND, nanos % 1_000_000_000);
        }
        if (fieldValues.containsKey(MICRO_OF_DAY)) {
            long micros = takeField(MICRO_OF_DAY, lenient);
            addFieldValue(MICRO_OF_DAY, SECOND_OF_DAY, micros / 1_000_000);
            addFieldValue(MICRO_OF_DAY, MICRO_OF_SECOND, micros % 1_000_000);
        }
        if (fieldValues.containsKey(MILLI_OF_DAY)) {
            long millis = takeField(MILLI_OF_DAY, lenient);
            addFieldValue(MILLI_OF_DAY, SECOND_OF_DAY, millis / 1_000);
            addFieldValue(MILLI_OF_DAY, MILLI_OF_SECOND, millis % 1_000);
        }
        if (fieldValues.containsKey(SECOND_OF_DAY)) {
            splitSeconds(SECOND_OF_DAY, takeField(SECOND_OF_DAY, lenient));
        }
        if (fieldValues.containsKey(MINUTE_OF_DAY)) {
            long minutes = takeField(MINUTE_OF_DAY, lenient);
            addFieldValue(MINUTE_OF_DAY, HOUR_OF_DAY, minutes / 60);
            addFieldValue(MINUTE_OF_DAY, MINUTE_OF_HOUR, minutes % 60);
        }
    }

    private void splitSeconds(TemporalField source, long seconds) {
        addFieldValue(source, HOUR_OF_DAY, seconds / 3600);
        addFieldValue(source, MINUTE_OF_HOUR, seconds / 60 % 60);
        addFieldValue(source, SECOND_OF_MINUTE, seconds % 60);
    }

    /** Folds the coarser fractions of the second into a parsed nanosecond. */
    private void mergeFractionsIntoNanos(boolean lenient) {
        if (!fieldValues.containsKey(NANO_OF_SECOND)) {
            return;
        }
        if (!lenient) {
            checkField(NANO_OF_SECOND);
        }
        if (fieldValues.containsKey(MICRO_OF_SECOND)) {
            if (!lenient) {
                checkField(MICRO_OF_SECOND);
            }
            foldFraction(MICRO_OF_SECOND, NANO_OF_SECOND, 1_000);
        }
        if (fieldValues.containsKey(MILLI_OF_SECOND)) {
            if (!lenient) {
                checkField(MILLI_OF_SECOND);
            }
            foldFraction(MILLI_OF_SECOND, NANO_OF_SECOND, 1_000_000);
        }
    }

    /**
     * With no nanosecond parsed, turns the millisecond and microsecond into one. They are range checked
     * only as nanoseconds, where a lenient value wraps.
     */
    private void mergeFractionsWithoutNanos() {
        if (fieldValues.containsKey(MILLI_OF_SECOND) && fieldValues.containsKey(MICRO_OF_SECOND)) {
            foldFraction(MILLI_OF_SECOND, MICRO_OF_SECOND, 1_000);
        }
        Long micros = fieldValues.remove(MICRO_OF_SECOND);
        if (micros != null) {
            addFieldValue(MICRO_OF_SECOND, NANO_OF_SECOND, micros * 1_000);
        }
        Long millis = fieldValues.remove(MILLI_OF_SECOND);
        if (millis != null) {
            addFieldValue(MILLI_OF_SECOND, NANO_OF_SECOND, millis * 1_000_000);
        }
    }

    /** Folds the coarse fraction into the fine one, which must agree and keeps its lower digits. */
    private void foldFraction(ChronoField coarse, ChronoField fine, long ratio) {
        long value = fieldValues.remove(coarse);
        addFieldValue(coarse, fine, value * ratio + fieldValues.get(fine) % ratio);
    }

    /**
     * A day period says which half of the day an hour of AM/PM is in, the minute counted. By probe a
     * lenient hour or minute outside its range is wrapped into it for this choice, and an hour that
     * fits neither half stays in the morning and is not refused.
     */
    private void mergeDayPeriodHour(boolean lenient) {
        if (dayPeriod == null || !fieldValues.containsKey(HOUR_OF_AMPM)) {
            return;
        }
        long hour = takeField(HOUR_OF_AMPM, lenient);
        long minute = fieldValues.getOrDefault(MINUTE_OF_HOUR, 0L);
        boolean afternoon = dayPeriod.includes(Math.floorMod(hour, 12) * 60 + Math.floorMod(minute, 60) + 12 * 60);
        addFieldValue(HOUR_OF_AMPM, HOUR_OF_DAY, afternoon ? Math.addExact(hour, 12) : hour);
        dayPeriodCombined = true;
    }

    /**
     * Range checks what stays behind: the AM/PM fields, and with no hour of day, from which no time
     * is built, the smaller fields too.
     */
    private void checkUnusedTimeFields() {
        boolean noHour = !fieldValues.containsKey(HOUR_OF_DAY);
        // With no hour and both of these out of range, a JVM names either one from run to run.
        if (noHour) {
            checkField(SECOND_OF_MINUTE);
            checkField(MINUTE_OF_HOUR);
        }
        checkField(HOUR_OF_AMPM);
        if (noHour) {
            checkField(NANO_OF_SECOND);
        }
        checkField(AMPM_OF_DAY);
    }

    /**
     * With no clock field, a day period or an AM/PM resolves to the middle of its span. A strict
     * parse leaves it unresolved.
     */
    private void resolveDayPeriodTime(ResolverStyle resolverStyle) {
        if (resolverStyle == ResolverStyle.STRICT || time != null) {
            return;
        }
        for (TemporalField field : fieldValues.keySet()) {
            if (field.isTimeBased() && field != AMPM_OF_DAY) {
                return;
            }
        }
        if (dayPeriod != null) {
            addObject(dayPeriod.midpoint());
        } else if (fieldValues.containsKey(AMPM_OF_DAY)) {
            long ap = fieldValues.get(AMPM_OF_DAY);
            AMPM_OF_DAY.checkValidValue(ap);
            addObject(LocalTime.of(ap == 0 ? 6 : 18, 0));
        }
    }

    private void resolveTimeInferZeroes(ResolverStyle resolverStyle) {
        Long hod = fieldValues.get(HOUR_OF_DAY);
        Long moh = fieldValues.get(MINUTE_OF_HOUR);
        Long som = fieldValues.get(SECOND_OF_MINUTE);
        Long nos = fieldValues.get(NANO_OF_SECOND);
        if (hod == null) {
            return;
        }
        if (moh == null && (som != null || nos != null)) {
            return;
        }
        if (moh != null && som == null && nos != null) {
            return;
        }
        if (resolverStyle != ResolverStyle.LENIENT) {
            if (hod != null) {
                if (nos == null) {
                    checkDayPeriod(hod, moh == null ? 0 : moh);
                }
                // With several fields out of range the minute is reported first (TimeParseFaults).
                if (moh != null) {
                    MINUTE_OF_HOUR.checkValidValue(moh);
                }
                if (resolverStyle == ResolverStyle.SMART
                        && hod == 24
                        && (moh == null || moh == 0)
                        && (som == null || som == 0)
                        && (nos == null || nos == 0)) {
                    hod = 0L;
                    excessDays = Period.ofDays(1);
                }
                int hodVal = HOUR_OF_DAY.checkValidIntValue(hod);
                if (moh != null) {
                    int mohVal = MINUTE_OF_HOUR.checkValidIntValue(moh);
                    if (som != null) {
                        int somVal = SECOND_OF_MINUTE.checkValidIntValue(som);
                        if (nos != null) {
                            int nosVal = NANO_OF_SECOND.checkValidIntValue(nos);
                            addObject(LocalTime.of(hodVal, mohVal, somVal, nosVal));
                        } else {
                            addObject(LocalTime.of(hodVal, mohVal, somVal));
                        }
                    } else {
                        if (nos == null) {
                            addObject(LocalTime.of(hodVal, mohVal));
                        }
                    }
                } else {
                    if (som == null && nos == null) {
                        addObject(LocalTime.of(hodVal, 0));
                    }
                }
            }
        } else {
            if (hod != null) {

                // The whole time is summed in nanoseconds with exact arithmetic, as the JVM does: a
                // sum past Long.MAX_VALUE fails with "long overflow" whichever fields were parsed.
                long totalNanos = Math.multiplyExact(hod.longValue(), 3600000000000L);
                if (moh != null) {
                    totalNanos = Math.addExact(totalNanos, Math.multiplyExact(moh.longValue(), 60000000000L));
                }
                if (som != null) {
                    totalNanos = Math.addExact(totalNanos, Math.multiplyExact(som.longValue(), 1000000000L));
                }
                if (nos != null) {
                    totalNanos = Math.addExact(totalNanos, nos.longValue());
                }
                int excessDays = (int) Math.floorDiv(totalNanos, 86400000000000L);  // at most 106752 days
                addObject(LocalTime.ofNanoOfDay(Math.floorMod(totalNanos, 86400000000000L)));
                this.excessDays = Period.ofDays(excessDays);
            }
        }
        fieldValues.remove(HOUR_OF_DAY);
        fieldValues.remove(MINUTE_OF_HOUR);
        fieldValues.remove(SECOND_OF_MINUTE);
        fieldValues.remove(NANO_OF_SECOND);
    }

    /**
     * A day period refuses the parsed hour and minute before either is range checked, and the message
     * gives them as parsed (TimeParseFaults). With a nanosecond the resolved time is checked instead.
     */
    private void checkDayPeriod(long hour, long minute) {
        // The minute of the day wraps on overflow, as the JVM's does (TimeParseFaults).
        if (dayPeriod == null || dayPeriodCombined || dayPeriod.includes(hour * 60 + minute)) {
            return;
        }
        throw new DateTimeException("Conflict found: Resolved time " + twoDigits(hour) + ":" + twoDigits(minute)
                + " conflicts with " + dayPeriod);
    }

    private static String twoDigits(long value) {
        return value >= 0 && value < 10 ? "0" + value : Long.toString(value);
    }

    //-----------------------------------------------------------------------
    private void mergeInstantFields() {
        if (fieldValues.containsKey(INSTANT_SECONDS)) {
            if (zone != null) {
                mergeInstantFields0(zone);
            } else {
                Long offsetSecs = fieldValues.get(OFFSET_SECONDS);
                if (offsetSecs != null) {
                    ZoneOffset offset = ZoneOffset.ofTotalSeconds(offsetSecs.intValue());
                    mergeInstantFields0(offset);
                }
            }
        }
    }

    private void mergeInstantFields0(ZoneId selectedZone) {
        Instant instant = Instant.ofEpochSecond(fieldValues.remove(INSTANT_SECONDS));
        ChronoZonedDateTime<?> zdt = chrono.zonedDateTime(instant, selectedZone);
        // brolgac: the offset keeps the instant exact where the local time occurs twice.
        addFieldValue(INSTANT_SECONDS, OFFSET_SECONDS, zdt.getOffset().getTotalSeconds());
        if (date == null) {
            addObject(zdt.toLocalDate());
        } else {
            resolveMakeChanges(INSTANT_SECONDS, zdt.toLocalDate());
        }
        addFieldValue(INSTANT_SECONDS, SECOND_OF_DAY, zdt.toLocalTime().toSecondOfDay());
    }

    //-----------------------------------------------------------------------
    private void crossCheck() {
        // The date, then the time, then the two together, which only a user's field can need.
        if (date != null) {
            crossCheck(date);
        }
        if (time != null) {
            crossCheck(time);
            if (date != null && fieldValues.size() > 0) {
                crossCheck(date.atTime(time));
            }
        }
    }

    private void crossCheck(TemporalAccessor temporal) {
        Iterator<Entry<TemporalField, Long>> it = fieldValues.entrySet().iterator();
        while (it.hasNext()) {
            Entry<TemporalField, Long> entry = it.next();
            TemporalField field = entry.getKey();
            long value = entry.getValue();
            if (temporal.isSupported(field)) {
                long temporalValue;
                try {
                    temporalValue = temporal.getLong(field);
                } catch (RuntimeException ex) {
                    continue;
                }
                if (temporalValue != value) {
                    throw new DateTimeException("Conflict found: Field " + field + " " + temporalValue
                            + " differs from " + field + " " + value + " derived from " + temporal);
                }
                it.remove();
            }
        }
    }

    private void resolveFractional() {
        if (time == null
                && (fieldValues.containsKey(INSTANT_SECONDS)
                    || fieldValues.containsKey(SECOND_OF_DAY)
                    || fieldValues.containsKey(SECOND_OF_MINUTE))) {
            if (fieldValues.containsKey(NANO_OF_SECOND)) {
                long nos = fieldValues.get(NANO_OF_SECOND);
                fieldValues.put(MICRO_OF_SECOND, nos / 1000);
                fieldValues.put(MILLI_OF_SECOND, nos / 1000000);
            } else {
                fieldValues.put(NANO_OF_SECOND, 0L);
                fieldValues.put(MICRO_OF_SECOND, 0L);
                fieldValues.put(MILLI_OF_SECOND, 0L);
            }
        }
    }

    private void resolveInstant() {
        if (date != null && time != null) {
            Long offsetSecs = fieldValues.get(OFFSET_SECONDS);
            if (offsetSecs != null) {
                ZoneOffset offset = ZoneOffset.ofTotalSeconds(offsetSecs.intValue());
                long instant = date.atTime(time).atZone(offset).getLong(ChronoField.INSTANT_SECONDS);
                fieldValues.put(INSTANT_SECONDS, instant);
            }  else if (zone != null) {
                ChronoZonedDateTime<?> zoned = date.atTime(time).atZone(zone);
                // brolgac: at an overlap a standard or a generic name takes the later offset.
                if (zoneNameKind == 0 || zoneNameKind == 2) {
                    zoned = zoned.withLaterOffsetAtOverlap();
                }
                fieldValues.put(INSTANT_SECONDS, zoned.getLong(ChronoField.INSTANT_SECONDS));
            }
        }
    }

    //-----------------------------------------------------------------------
    /**
     * Builds the specified type from the values in this builder.
     * <p>
     * This attempts to build the specified type from this builder.
     * If the builder cannot return the type, an exception is thrown.
     *
     * @param <R>  the type to return
     * @param type  the type to invoke {@code from} on, not null
     * @return the extracted value, not null
     * @throws DateTimeException if an error occurs
     */
    public <R> R build(TemporalQuery<R> type) {
        return type.queryFrom(this);
    }

    //-----------------------------------------------------------------------
    @Override
    public boolean isSupported(TemporalField field) {
        if (field == null) {
            return false;
        }
        return fieldValues.containsKey(field)
                || (date != null && date.isSupported(field))
                || (time != null && time.isSupported(field));
    }

    @Override
    public long getLong(TemporalField field) {
        Objects.requireNonNull(field, "field");
        Long value = getFieldValue0(field);
        if (value == null) {
            if (date != null && date.isSupported(field)) {
                return date.getLong(field);
            }
            if (time != null && time.isSupported(field)) {
                return time.getLong(field);
            }
            throw new UnsupportedTemporalTypeException("Unsupported field: " + field);
        }
        return value;
    }

    @SuppressWarnings("unchecked")
    @Override
    public <R> R query(TemporalQuery<R> query) {
        if (query == TemporalQueries.zoneId()) {
            return (R) zone;
        } else if (query == TemporalQueries.chronology()) {
            return (R) chrono;
        } else if (query == TemporalQueries.localDate()) {
            return date != null ? (R) LocalDate.from(date) : null;
        } else if (query == TemporalQueries.localTime()) {
            return (R) time;
        } else if (query == TemporalQueries.offset() && zone instanceof ZoneOffset
                && !isSupported(OFFSET_SECONDS)) {
            // brolgac: an offset that is the zone answers too (fixture OffsetZoneParsing).
            return (R) zone;
        } else if (query == TemporalQueries.zone() || query == TemporalQueries.offset()) {
            return query.queryFrom(this);
        } else if (query == TemporalQueries.precision()) {
            return null;  // not a complete date/time
        }
        // inline TemporalAccessor.super.query(query) as an optimization
        // non-JDK classes are not permitted to make this optimization
        return query.queryFrom(this);
    }

    //-----------------------------------------------------------------------
    /** The JVM's form. A zone is followed by {@link #zoneNameKind}. */
    @Override
    public String toString() {
        String zoned = zone == null ? "" : "," + zone + "," + zoneNameKind;
        Object resolved = date == null ? time : time == null ? date : date + "T" + time;
        return fieldValues + "," + chrono + zoned + (resolved == null ? "" : " resolved to " + resolved);
    }

}
