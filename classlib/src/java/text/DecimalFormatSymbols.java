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
 *  Changed by the brolgac project: renamed from TeaVM's TDecimalFormatSymbols to java.text.DecimalFormatSymbols,
 *  and possibly edited since. classlib/imported.toml records the upstream file and commit.
 */
package java.text;

import java.util.Currency;
import java.util.Locale;
import java.util.Objects;
import brolga.internal.LocaleSupport;
import brolga.internal.LocaleData;

public class DecimalFormatSymbols implements Cloneable, java.io.Serializable {
    private Locale locale;
    private char zeroDigit;
    private char groupingSeparator;
    private char decimalSeparator;
    private char perMill;
    private char percent;
    private char digit;
    private char patternSeparator;
    private String nan;
    private String infinity;
    private char minusSign;
    private char monetaryDecimalSeparator;
    private String exponentSeparator;
    private char monetaryGroupingSeparator;
    private String currencySymbol;
    private String internationalCurrencySymbol;
    private Currency currency;
    private String selectedCurrencyCode;
    private boolean currencySymbolKnown;
    private boolean currencyCodeKnown;
    private boolean currencyKnown;

    public DecimalFormatSymbols() {
        this(Locale.getDefault(Locale.Category.FORMAT));
    }

    public DecimalFormatSymbols(Locale locale) {
        this.locale = Objects.requireNonNull(locale);
        initData();
    }

    // brolgac: the root, English and US English values from the generated LocaleData, in place
    // of TeaVM's CLDR tables. Other locales have no data.
    private void initData() {
        requireData(locale);
        zeroDigit = '0';
        groupingSeparator = LocaleData.GROUPING_SEPARATOR;
        decimalSeparator = LocaleData.DECIMAL_SEPARATOR;
        perMill = LocaleData.PER_MILL;
        percent = LocaleData.PERCENT;
        digit = '#';
        patternSeparator = LocaleData.PATTERN_SEPARATOR;
        nan = LocaleData.NOT_A_NUMBER;
        infinity = LocaleData.INFINITY;
        minusSign = LocaleData.MINUS_SIGN;
        monetaryDecimalSeparator = LocaleData.DECIMAL_SEPARATOR;
        monetaryGroupingSeparator = LocaleData.GROUPING_SEPARATOR;
        String regional = LocaleSupport.regionExponent(locale);
        exponentSeparator = regional == null ? LocaleData.EXPONENT_SEPARATOR : regional;
        if (!locale.getCountry().equals("US")) {
            selectCurrency("XXX");
            return;
        }
        String code = LocaleSupport.selectedCurrency(locale);
        if (code != null) {
            selectCurrency(code);
            String symbol = LocaleSupport.selectedSymbol(locale);
            if (symbol != null) {
                currencySymbol = symbol;
                currencySymbolKnown = true;
            }
        } else {
            String symbol = LocaleSupport.selectedSymbol(locale);
            if (symbol != null) {
                currencySymbol = symbol;
                currencySymbolKnown = true;
            }
        }
    }

    private void selectCurrency(String code) {
        selectedCurrencyCode = code;
        internationalCurrencySymbol = code;
        currencyCodeKnown = true;
        if (!code.equals("USD") && !code.equals("XXX")) {
            currency = null;
            currencySymbol = null;
            currencyKnown = false;
            currencySymbolKnown = false;
            return;
        }
        currency = Currency.getInstance(code);
        currencyKnown = true;
        currencySymbol = currency.getSymbol(locale);
        currencySymbolKnown = true;
    }

    /** Throws unless the locale is one this library has number formatting data for. */
    static void requireData(Locale locale) {
        LocaleSupport.requireNoUnicodeKey(locale, "nu", "number formatting");
        LocaleSupport.requireNumberData(locale);
        if (!LocaleSupport.hasFormattingData(locale)) {
            throw LocaleSupport.missing("number formatting data for locale " + locale, locale);
        }
    }

    public static Locale[] getAvailableLocales() {
        return Locale.getAvailableLocales();
    }

    public String getCurrencySymbol() {
        if (!currencySymbolKnown) {
            throw LocaleSupport.missingCurrency(locale, "currency symbols");
        }
        return currencySymbol;
    }

    public void setCurrencySymbol(String currency) {
        currencySymbol = Objects.requireNonNull(currency);
        currencySymbolKnown = true;
    }

    public String getInternationalCurrencySymbol() {
        if (!currencyCodeKnown) {
            throw LocaleSupport.missingCurrency(locale, "currency codes");
        }
        return internationalCurrencySymbol;
    }

    // An invalid code changes only the ISO string, as on the JVM. A valid code without data
    // invalidates the earlier currency and symbol rather than leaving them readable.
    public void setInternationalCurrencySymbol(String currencyCode) {
        Objects.requireNonNull(currencyCode);
        if (LocaleSupport.validCurrencyCode(currencyCode)) {
            selectCurrency(currencyCode);
        } else {
            internationalCurrencySymbol = currencyCode;
            currencyCodeKnown = true;
        }
    }

    public Currency getCurrency() {
        if (!currencyKnown) {
            throw LocaleSupport.missingCurrency(locale, "currency data");
        }
        return currency;
    }

    boolean hasCurrency(Currency currency) {
        return currencyKnown && getCurrency() == Objects.requireNonNull(currency);
    }

    public void setCurrency(Currency currency) {
        String symbol = Objects.requireNonNull(currency).getSymbol(locale);
        this.currency = currency;
        selectedCurrencyCode = currency.getCurrencyCode();
        internationalCurrencySymbol = currency.getCurrencyCode();
        currencySymbol = symbol;
        currencyKnown = true;
        currencySymbolKnown = true;
        currencyCodeKnown = true;
    }

    public char getMonetaryGroupingSeparator() {
        return monetaryGroupingSeparator;
    }

    public void setMonetaryGroupingSeparator(char monetaryGroupingSeparator) {
        this.monetaryGroupingSeparator = monetaryGroupingSeparator;
    }

    public static final DecimalFormatSymbols getInstance() {
        return new DecimalFormatSymbols();
    }

    public static final DecimalFormatSymbols getInstance(Locale locale) {
        return new DecimalFormatSymbols(locale);
    }

    public char getZeroDigit() {
        return zeroDigit;
    }

    public void setZeroDigit(char zeroDigit) {
        this.zeroDigit = zeroDigit;
    }

    public char getGroupingSeparator() {
        return groupingSeparator;
    }

    public void setGroupingSeparator(char groupingSeparator) {
        this.groupingSeparator = groupingSeparator;
    }

    public char getPerMill() {
        return perMill;
    }

    public void setPerMill(char perMill) {
        this.perMill = perMill;
    }

    public char getPercent() {
        return percent;
    }

    public void setPercent(char percent) {
        this.percent = percent;
    }

    public Locale getLocale() {
        return locale;
    }

    public char getDecimalSeparator() {
        return decimalSeparator;
    }

    public void setDecimalSeparator(char decimalSeparator) {
        this.decimalSeparator = decimalSeparator;
    }

    public char getDigit() {
        return digit;
    }

    public void setDigit(char digit) {
        this.digit = digit;
    }

    public char getPatternSeparator() {
        return patternSeparator;
    }

    public void setPatternSeparator(char patternSeparator) {
        this.patternSeparator = patternSeparator;
    }

    public String getNaN() {
        return nan;
    }

    public void setNaN(String naN) {
        nan = naN;
    }

    public String getInfinity() {
        return infinity;
    }

    public void setInfinity(String infinity) {
        this.infinity = infinity;
    }

    public char getMinusSign() {
        return minusSign;
    }

    public void setMinusSign(char minusSign) {
        this.minusSign = minusSign;
    }

    public char getMonetaryDecimalSeparator() {
        return monetaryDecimalSeparator;
    }

    public void setMonetaryDecimalSeparator(char monetaryDecimalSeparator) {
        this.monetaryDecimalSeparator = monetaryDecimalSeparator;
    }

    public String getExponentSeparator() {
        return exponentSeparator;
    }

    public void setExponentSeparator(String exponentSeparator) {
        this.exponentSeparator = Objects.requireNonNull(exponentSeparator);
    }

    @Override
    public boolean equals(Object obj) {
        if (obj == this) {
            return true;
        }
        if (obj == null || obj.getClass() != getClass()) {
            return false;
        }
        DecimalFormatSymbols that = (DecimalFormatSymbols) obj;
        // A currency without data here has no Currency object, so its code stands for it.
        return locale.equals(that.locale)
                && zeroDigit == that.zeroDigit
                && groupingSeparator == that.groupingSeparator
                && decimalSeparator == that.decimalSeparator
                && perMill == that.perMill
                && percent == that.percent
                && digit == that.digit
                && patternSeparator == that.patternSeparator
                && Objects.equals(nan, that.nan)
                && Objects.equals(infinity, that.infinity)
                && minusSign == that.minusSign
                && monetaryDecimalSeparator == that.monetaryDecimalSeparator
                && exponentSeparator.equals(that.exponentSeparator)
                && monetaryGroupingSeparator == that.monetaryGroupingSeparator
                && Objects.equals(currencySymbol, that.currencySymbol)
                && Objects.equals(internationalCurrencySymbol, that.internationalCurrencySymbol)
                && currency == that.currency
                && Objects.equals(selectedCurrencyCode, that.selectedCurrencyCode);
    }

    @Override
    public int hashCode() {
        return Objects.hash(zeroDigit, groupingSeparator, decimalSeparator, perMill, percent, digit,
                patternSeparator, nan, infinity, minusSign, exponentSeparator, locale, currencySymbol);
    }

    @Override
    public Object clone() {
        try {
            return super.clone();
        } catch (CloneNotSupportedException e) {
            throw new AssertionError("This exception should not been thrown", e);
        }
    }
}
