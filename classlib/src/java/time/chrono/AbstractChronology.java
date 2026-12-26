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
 *  Changed by the brolgac project: renamed from TeaVM's org.threeten.bp.chrono.AbstractChronology to java.time.chrono.AbstractChronology,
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
package java.time.chrono;

import static java.time.temporal.ChronoField.ALIGNED_DAY_OF_WEEK_IN_MONTH;
import static java.time.temporal.ChronoField.ALIGNED_DAY_OF_WEEK_IN_YEAR;
import static java.time.temporal.ChronoField.ALIGNED_WEEK_OF_MONTH;
import static java.time.temporal.ChronoField.ALIGNED_WEEK_OF_YEAR;
import static java.time.temporal.ChronoField.DAY_OF_MONTH;
import static java.time.temporal.ChronoField.DAY_OF_WEEK;
import static java.time.temporal.ChronoField.DAY_OF_YEAR;
import static java.time.temporal.ChronoField.EPOCH_DAY;
import static java.time.temporal.ChronoField.ERA;
import static java.time.temporal.ChronoField.MONTH_OF_YEAR;
import static java.time.temporal.ChronoField.PROLEPTIC_MONTH;
import static java.time.temporal.ChronoField.YEAR;
import static java.time.temporal.ChronoField.YEAR_OF_ERA;
import static java.time.temporal.ChronoUnit.DAYS;
import static java.time.temporal.ChronoUnit.MONTHS;
import static java.time.temporal.ChronoUnit.WEEKS;
import static java.time.temporal.TemporalAdjusters.lastDayOfMonth;
import static java.time.temporal.TemporalAdjusters.nextOrSame;
import java.time.temporal.ChronoField;
import java.util.List;
import java.util.Map;
import java.time.DateTimeException;
import java.time.DayOfWeek;
import java.time.format.ResolverStyle;
import java.time.temporal.TemporalField;

/**
 * An abstract implementation of {@code Chronology}.
 *
 * <h3>Specification for implementors</h3>
 * This class must be implemented with care to ensure other classes operate correctly.
 * All implementations that can be instantiated must be final, immutable and thread-safe.
 * Subclasses should be Serializable wherever possible.
 */
public abstract class AbstractChronology implements Chronology {

    /**
     * The combinations of fields that make a date together with a year, in the order they are tried.
     * The Javadoc of {@link #resolveDate} lists them, but by probe a JVM tries a day of the year
     * after the weeks of a month. Each starts with the field that counts days. A week has three
     * fields when it is a week of a month, and two when it is a week of the year.
     */
    private static final ChronoField[][] DATE_FIELDS = {
        {DAY_OF_MONTH, MONTH_OF_YEAR},
        {ALIGNED_DAY_OF_WEEK_IN_MONTH, ALIGNED_WEEK_OF_MONTH, MONTH_OF_YEAR},
        {DAY_OF_WEEK, ALIGNED_WEEK_OF_MONTH, MONTH_OF_YEAR},
        {DAY_OF_YEAR},
        {ALIGNED_DAY_OF_WEEK_IN_YEAR, ALIGNED_WEEK_OF_YEAR},
        {DAY_OF_WEEK, ALIGNED_WEEK_OF_YEAR},
    };

    /**
     * Creates an instance.
     */
    protected AbstractChronology() {
    }

    //-----------------------------------------------------------------------
    @Override
    public int compareTo(Chronology other) {
        return getId().compareTo(other.getId());
    }

    @Override
    public boolean equals(Object obj) {
        if (this == obj) {
           return true;
        }
        if (obj instanceof Chronology) {
            return compareTo((Chronology) obj) == 0;
        }
        return false;
    }

    @Override
    public int hashCode() {
        return getClass().hashCode() ^ getId().hashCode();
    }

    @Override
    public String toString() {
        return getId();
    }

    /**
     * Resolves parsed {@code ChronoField} values into a date during parsing, as most
     * chronologies do: through the epoch day, the proleptic month, the era and the
     * combinations of year with month, day, aligned week or day of year.
     *
     * @param fieldValues  the map of fields to values, which can be updated, not null
     * @param resolverStyle  the requested type of resolve, not null
     * @return the resolved date, null if insufficient information to create a date
     * @throws DateTimeException if the date cannot be resolved, typically
     *  because of a conflict in the input data
     */
    @Override
    public ChronoLocalDate resolveDate(Map<TemporalField, Long> fieldValues, ResolverStyle resolverStyle) {
        Long epochDay = fieldValues.remove(EPOCH_DAY);
        if (epochDay != null) {
            return dateEpochDay(epochDay);
        }
        splitProlepticMonth(fieldValues, resolverStyle);
        resolveEra(fieldValues, resolverStyle);
        if (!fieldValues.containsKey(YEAR)) {
            return null;
        }
        for (ChronoField[] fields : DATE_FIELDS) {
            if (containsAll(fieldValues, fields)) {
                ChronoField dayField = fields[0];
                if (dayField == DAY_OF_MONTH) {
                    return resolveMonthDay(fieldValues, resolverStyle);
                }
                if (dayField == DAY_OF_YEAR) {
                    return resolveYearDay(fieldValues, resolverStyle);
                }
                return resolveWeek(fieldValues, resolverStyle, fields.length == 3, dayField);
            }
        }
        return null;
    }

    private static boolean containsAll(Map<TemporalField, Long> fieldValues, ChronoField[] fields) {
        for (ChronoField field : fields) {
            if (!fieldValues.containsKey(field)) {
                return false;
            }
        }
        return true;
    }

    /**
     * Splits a proleptic month into a year and a month by the arithmetic of this chronology's
     * dates. A program sees every call made for this, and they are those that
     * tests/probes/ChronologyResolve.java records.
     */
    private void splitProlepticMonth(Map<TemporalField, Long> fieldValues, ResolverStyle resolverStyle) {
        Long prolepticMonth = fieldValues.remove(PROLEPTIC_MONTH);
        if (prolepticMonth == null) {
            return;
        }
        if (resolverStyle != ResolverStyle.LENIENT) {
            // The field's own range: the probe's chronology is not asked for its range.
            PROLEPTIC_MONTH.checkValidValue(prolepticMonth);
        }
        // Today, on the first of its month so that any month can take its place.
        ChronoLocalDate inMonth = dateNow().with(DAY_OF_MONTH, 1).with(PROLEPTIC_MONTH, prolepticMonth);
        // The month is read and merged before the year is read.
        Chronologies.updateResolveMap(fieldValues, MONTH_OF_YEAR, inMonth.get(MONTH_OF_YEAR));
        Chronologies.updateResolveMap(fieldValues, YEAR, inMonth.get(YEAR));
    }

    /**
     * Turns a year-of-era into a year, when an era is given or can be assumed. The probes named
     * here, of which methods of a chronology are called and what stays in the map, are in
     * tests/fixtures/TimeResolveEra.java.
     */
    private void resolveEra(Map<TemporalField, Long> fieldValues, ResolverStyle resolverStyle) {
        Long written = fieldValues.remove(YEAR_OF_ERA);
        if (written == null) {
            // An era alone is validated and stays.
            Long alone = fieldValues.get(ERA);
            if (alone != null) {
                range(ERA).checkValidValue(alone, ERA);
            }
            return;
        }
        Long era = fieldValues.remove(ERA);
        // By probe, the year-of-era is checked before anything about the era, and in lenient
        // mode the one check is that it fits an int.
        int yearOfEra = resolverStyle == ResolverStyle.LENIENT
                ? Math.toIntExact(written)
                : range(YEAR_OF_ERA).checkValidIntValue(written, YEAR_OF_ERA);
        if (resolverStyle == ResolverStyle.STRICT && era == null && !fieldValues.containsKey(YEAR)) {
            // "No era is assumed and the YEAR_OF_ERA is left untouched."
            fieldValues.put(YEAR_OF_ERA, written);
            return;
        }
        int year = yearFor(yearOfEra, era, fieldValues.get(YEAR));
        Chronologies.updateResolveMap(fieldValues, YEAR, year);
    }

    /**
     * The year a year-of-era stands for. Its era is the one given. Without one, by probe it is the
     * era in which the given year begins, and without a year too it is the last of {@link #eras},
     * where a calendar that has none counts its years of era as years.
     */
    private int yearFor(int yearOfEra, Long era, Long year) {
        if (era != null) {
            return prolepticYear(eraOf(range(ERA).checkValidIntValue(era, ERA)), yearOfEra);
        }
        if (year != null) {
            ChronoLocalDate newYear = dateYearDay(range(YEAR).checkValidIntValue(year, YEAR), 1);
            return prolepticYear(newYear.getEra(), yearOfEra);
        }
        List<Era> known = eras();
        return known.isEmpty() ? yearOfEra : prolepticYear(known.get(known.size() - 1), yearOfEra);
    }

    /** Removes a field and checks it against this chronology's range for it. */
    private int take(Map<TemporalField, Long> fieldValues, ChronoField field) {
        return range(field).checkValidIntValue(fieldValues.remove(field), field);
    }

    /** Removes a field that counts from 1, and returns how far it is past the first. */
    private static long fromFirst(Map<TemporalField, Long> fieldValues, ChronoField field) {
        return Math.subtractExact(fieldValues.remove(field), 1);
    }

    /**
     * A date from a month of the year and a day of that month. Smart mode takes the last day of the
     * month when {@code date} refuses the day with a {@code DateTimeException}, even a day inside a
     * gap in the month, and asks the calendar which day is last
     * (tests/probes/ChronologyResolve.java).
     */
    private ChronoLocalDate resolveMonthDay(Map<TemporalField, Long> fieldValues, ResolverStyle resolverStyle) {
        int year = take(fieldValues, YEAR);
        if (resolverStyle == ResolverStyle.LENIENT) {
            long months = fromFirst(fieldValues, MONTH_OF_YEAR);
            long days = fromFirst(fieldValues, DAY_OF_MONTH);
            return date(year, 1, 1).plus(months, MONTHS).plus(days, DAYS);
        }
        int month = take(fieldValues, MONTH_OF_YEAR);
        int day = take(fieldValues, DAY_OF_MONTH);
        try {
            return date(year, month, day);
        } catch (DateTimeException refused) {
            if (resolverStyle == ResolverStyle.STRICT) {
                throw refused;
            }
            return date(year, month, 1).with(lastDayOfMonth());
        }
    }

    /** A date from a day of the year. */
    private ChronoLocalDate resolveYearDay(Map<TemporalField, Long> fieldValues, ResolverStyle resolverStyle) {
        int year = take(fieldValues, YEAR);
        if (resolverStyle == ResolverStyle.LENIENT) {
            long days = fromFirst(fieldValues, DAY_OF_YEAR);
            return dateYearDay(year, 1).plus(days, DAYS);
        }
        return dateYearDay(year, take(fieldValues, DAY_OF_YEAR));
    }

    /**
     * The next or same day of the week that is {@code days} past a Monday, the field's value minus 1.
     * Outside 0 to 6 it counts on by whole weeks, so 7 is the Monday a week later and -1 the Sunday
     * a week earlier (tests/fixtures/TimeWeekDatesDocumented.java).
     */
    static ChronoLocalDate onCountedDay(ChronoLocalDate date, long days) {
        DayOfWeek named = DayOfWeek.of((int) Math.floorMod(days, 7L) + 1);
        return date.plus(Math.floorDiv(days, 7L), WEEKS).with(nextOrSame(named));
    }

    /** A date from a week of the month or of the year, and a day in that week. */
    private ChronoLocalDate resolveWeek(Map<TemporalField, Long> fieldValues, ResolverStyle resolverStyle,
            boolean ofMonth, ChronoField dayField) {
        int year = take(fieldValues, YEAR);
        ChronoField weekField = ofMonth ? ALIGNED_WEEK_OF_MONTH : ALIGNED_WEEK_OF_YEAR;
        if (resolverStyle == ResolverStyle.LENIENT) {
            long months = ofMonth ? fromFirst(fieldValues, MONTH_OF_YEAR) : 0;
            long weeks = fromFirst(fieldValues, weekField);
            long days = fromFirst(fieldValues, dayField);
            ChronoLocalDate date = ofMonth ? date(year, 1, 1).plus(months, MONTHS) : dateYearDay(year, 1);
            date = date.plus(weeks, WEEKS);
            return dayField == DAY_OF_WEEK ? onCountedDay(date, days) : date.plus(days, DAYS);
        }
        int month = ofMonth ? take(fieldValues, MONTH_OF_YEAR) : 1;
        int week = take(fieldValues, weekField);
        int day = take(fieldValues, dayField);
        ChronoLocalDate first = ofMonth ? date(year, month, 1) : dateYearDay(year, 1);
        ChronoLocalDate date = dayField == DAY_OF_WEEK
                ? first.plus(week - 1, WEEKS).with(nextOrSame(DayOfWeek.of(day)))
                : first.plus((week - 1) * 7 + day - 1, DAYS);
        if (resolverStyle == ResolverStyle.STRICT
                && (ofMonth ? date.get(MONTH_OF_YEAR) != month : date.get(YEAR) != year)) {
            throw new DateTimeException("Strict mode rejected resolved date as it is in a different "
                    + (ofMonth ? "month" : "year"));
        }
        return date;
    }
}
