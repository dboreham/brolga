/*
 *  Copyright 2014 Alexey Andreev.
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
 *  Changed by the brolgac project: renamed from TeaVM's TNumberFormat to java.text.NumberFormat,
 *  and possibly edited since. classlib/imported.toml records the upstream file and commit.
 */
package java.text;

import java.math.RoundingMode;
import java.util.Objects;
import java.math.BigInteger;
import java.util.Currency;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import brolga.internal.LocaleData;
import brolga.internal.LocaleSupport;

public abstract class NumberFormat extends Format {
    public static final int INTEGER_FIELD = 0;
    public static final int FRACTION_FIELD = 1;
    private boolean groupingUsed = true;
    private boolean parseIntegerOnly;
    private int maximumIntegerDigits = 40;
    private int minimumIntegerDigits = 1;
    private int maximumFractionDigits = 3;
    private int minimumFractionDigits;
    private RoundingMode roundingMode = RoundingMode.HALF_EVEN;

    protected NumberFormat() {
    }

    @Override
    public Object clone() {
        return super.clone();
    }

    // brolgac: as the JDK documents, only subclasses that support currencies implement these.
    public Currency getCurrency() {
        throw new UnsupportedOperationException();
    }

    public void setCurrency(Currency currency) {
        throw new UnsupportedOperationException();
    }

    @Override
    public boolean equals(Object object) {
        if (object == this) {
            return true;
        }
        // brolgac: by class, as documented (fixture FormatEquals).
        if (object == null || getClass() != object.getClass()) {
            return false;
        }
        NumberFormat obj = (NumberFormat) object;
        return groupingUsed == obj.groupingUsed
                && parseIntegerOnly == obj.parseIntegerOnly
                && maximumFractionDigits == obj.maximumFractionDigits
                && maximumIntegerDigits == obj.maximumIntegerDigits
                && minimumFractionDigits == obj.minimumFractionDigits
                && minimumIntegerDigits == obj.minimumIntegerDigits
                && roundingMode == obj.roundingMode;
    }

    public final String format(double value) {
        return format(value, new StringBuffer(), new FieldPosition(0)).toString();
    }

    public abstract StringBuffer format(double value, StringBuffer buffer, FieldPosition field);

    public final String format(long value) {
        return format(value, new StringBuffer(), new FieldPosition(0)).toString();
    }

    public abstract StringBuffer format(long value, StringBuffer buffer, FieldPosition field);

    @Override
    public StringBuffer format(Object object, StringBuffer buffer, FieldPosition field) {
        // The message is the JVM's for null too (tests/probes/rewrite/NumberFormatProbe.java).
        return switch (object) {
            case Number number when holdsLong(number) -> format(number.longValue(), buffer, field);
            case BigInteger big when big.bitLength() < 64 -> format(big.longValue(), buffer, field);
            case Number number -> format(number.doubleValue(), buffer, field);
            case null, default -> throw new IllegalArgumentException("Cannot format given Object as a Number");
        };
    }

    /**
     * Whether {@code number} is of a whole-number type whose value is the long it holds. The
     * documentation says "integral type values" without naming the classes. These six, subclasses
     * of the atomics too, keep every digit past 2^53 or are formatted by their longValue();
     * LongAdder and LongAccumulator round as a double does
     * (tests/probes/DecimalFormatLongClasses.java). BigInteger is not one: DecimalFormat's iterator
     * shows the whole value of a subclass whose longValue() says otherwise.
     */
    static boolean holdsLong(Object number) {
        return switch (number) {
            case Byte _, Short _, Integer _, Long _, AtomicInteger _, AtomicLong _ -> true;
            case null, default -> false;
        };
    }

    public static Locale[] getAvailableLocales() {
        return Locale.getAvailableLocales();
    }

    public static final NumberFormat getIntegerInstance() {
        return getIntegerInstance(Locale.getDefault(Locale.Category.FORMAT));
    }

    public static NumberFormat getIntegerInstance(Locale locale) {
        DecimalFormat format = (DecimalFormat) getNumberInstance(locale);
        format.setMaximumFractionDigits(0);
        format.setDecimalSeparatorAlwaysShown(false);
        format.setParseIntegerOnly(true);
        return format;
    }

    public static final NumberFormat getInstance() {
        return getNumberInstance();
    }

    public static NumberFormat getInstance(Locale locale) {
        return getNumberInstance(locale);
    }

    public int getMaximumFractionDigits() {
        return maximumFractionDigits;
    }

    public int getMaximumIntegerDigits() {
        return maximumIntegerDigits;
    }

    public int getMinimumFractionDigits() {
        return minimumFractionDigits;
    }

    public int getMinimumIntegerDigits() {
        return minimumIntegerDigits;
    }

    public static final NumberFormat getNumberInstance() {
        return getNumberInstance(Locale.getDefault(Locale.Category.FORMAT));
    }

    // brolgac: the patterns of the root, English and US English locales from the generated
    // LocaleData, in place of TeaVM's CLDR tables.
    public static NumberFormat getNumberInstance(Locale locale) {
        return new DecimalFormat(LocaleData.DECIMAL_PATTERN, DecimalFormatSymbols.getInstance(locale));
    }

    public static final NumberFormat getPercentInstance() {
        return getPercentInstance(Locale.getDefault(Locale.Category.FORMAT));
    }

    public static NumberFormat getPercentInstance(Locale locale) {
        return new DecimalFormat(LocaleData.PERCENT_PATTERN, DecimalFormatSymbols.getInstance(locale));
    }

    public static final NumberFormat getCurrencyInstance() {
        return getCurrencyInstance(Locale.getDefault(Locale.Category.FORMAT));
    }

    public static NumberFormat getCurrencyInstance(Locale locale) {
        LocaleSupport.requireCurrencyFactoryData(locale);
        String pattern = locale.getLanguage().isEmpty()
                || LocaleSupport.hasUnmatchedDateScript(locale)
                ? LocaleData.ROOT_CURRENCY_PATTERN
                : LocaleData.CURRENCY_PATTERN;
        return new DecimalFormat(pattern, DecimalFormatSymbols.getInstance(locale));
    }

    @Override
    public int hashCode() {
        return (groupingUsed ? 1231 : 1237) + (parseIntegerOnly ? 1231 : 1237)
                + maximumFractionDigits + maximumIntegerDigits
                + minimumFractionDigits + minimumIntegerDigits
                + roundingMode.hashCode();
    }

    public boolean isGroupingUsed() {
        return groupingUsed;
    }

    public boolean isParseIntegerOnly() {
        return parseIntegerOnly;
    }

    public Number parse(String string) throws ParseException {
        ParsePosition pos = new ParsePosition(0);
        Number number = parse(string, pos);
        if (pos.getIndex() == 0) {
            throw new ParseException("Unparseable number: \"" + string + "\"", pos.getErrorIndex());
        }
        return number;
    }

    public abstract Number parse(String string, ParsePosition position);

    @Override
    public final Object parseObject(String string, ParsePosition position) {
        return parse(string, position);
    }

    public void setGroupingUsed(boolean value) {
        groupingUsed = value;
    }

    public void setMaximumFractionDigits(int value) {
        maximumFractionDigits = value < 0 ? 0 : value;
        if (maximumFractionDigits < minimumFractionDigits) {
            minimumFractionDigits = maximumFractionDigits;
        }
    }

    public void setMaximumIntegerDigits(int value) {
        maximumIntegerDigits = value < 0 ? 0 : value;
        if (maximumIntegerDigits < minimumIntegerDigits) {
            minimumIntegerDigits = maximumIntegerDigits;
        }
    }

    public void setMinimumFractionDigits(int value) {
        minimumFractionDigits = value < 0 ? 0 : value;
        if (maximumFractionDigits < minimumFractionDigits) {
            maximumFractionDigits = minimumFractionDigits;
        }
    }

    public void setMinimumIntegerDigits(int value) {
        minimumIntegerDigits = value < 0 ? 0 : value;
        if (maximumIntegerDigits < minimumIntegerDigits) {
            maximumIntegerDigits = minimumIntegerDigits;
        }
    }

    public void setParseIntegerOnly(boolean value) {
        parseIntegerOnly = value;
    }

    public RoundingMode getRoundingMode() {
        return roundingMode;
    }

    public void setRoundingMode(RoundingMode roundingMode) {
        this.roundingMode = Objects.requireNonNull(roundingMode);
    }

    public static class Field extends Format.Field {
        public static final Field SIGN = new Field("sign");
        public static final Field INTEGER = new Field("integer");
        public static final Field FRACTION = new Field("fraction");
        public static final Field EXPONENT = new Field("exponent");
        public static final Field EXPONENT_SIGN = new Field("exponent sign");
        public static final Field EXPONENT_SYMBOL = new Field("exponent symbol");
        public static final Field DECIMAL_SEPARATOR = new Field("decimal separator");
        public static final Field GROUPING_SEPARATOR = new Field("grouping separator");
        public static final Field PERCENT = new Field("percent");
        public static final Field PERMILLE = new Field("per mille");
        public static final Field CURRENCY = new Field("currency");

        protected Field(String fieldName) {
            super(fieldName);
        }
    }
}
