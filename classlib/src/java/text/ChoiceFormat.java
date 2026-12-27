/*
 *  Copyright 2017 Alexey Andreev.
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
 *  Changed by the brolgac project: renamed from TeaVM's TChoiceFormat to java.text.ChoiceFormat,
 *  and possibly edited since. classlib/imported.toml records the upstream file and commit.
 */

package java.text;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Objects;
import java.util.List;

public class ChoiceFormat extends NumberFormat {
    private double[] choiceLimits;
    private String[] choiceFormats;

    // brolgac: the constructors call no method a subclass can override, by probe (fixture
    // ChoiceSubclasses). The program's own choices may hold any message element (see MessageFormat).
    public ChoiceFormat(double[] limits, String[] formats) {
        MessageFormat.keepNewerTypes();
        choose(limits, formats);
    }

    public ChoiceFormat(String template) {
        MessageFormat.keepNewerTypes();
        read(template);
    }

    /** brolgac: the choice format of a message pattern's element, which the program did not make. */
    ChoiceFormat(String template, Void fromMessage) {
        read(template);
    }

    // brolgac: a parser that reads limits with Double.parseDouble and reports the JDK's errors.
    public void applyPattern(String template) {
        MessageFormat.keepNewerTypes();
        read(template);
    }

    private void read(String template) {
        List<Double> limits = new ArrayList<>();
        List<String> formats = new ArrayList<>();
        int length = template.length();
        int index = 0;
        while (index < length) {
            StringBuilder before = new StringBuilder();
            int relation = unquote(template, index, "#<\u2264|", before);
            if (relation == length) {
                break;
            }
            String limitText = before.toString();
            char kind = template.charAt(relation);
            if (kind == '|') {
                if (!limitText.trim().isEmpty()) {
                    throw new IllegalArgumentException("Each interval must contain a number before a format");
                }
                index = relation + 1;
                continue;
            }
            if (limitText.isEmpty()) {
                throw new IllegalArgumentException("Each interval must contain a number before a format");
            }
            double limit = limitValue(limitText);
            if (kind == '<' && limit != Double.NEGATIVE_INFINITY) {
                limit = nextDouble(limit);
            }
            if (!limits.isEmpty() && limit <= limits.get(limits.size() - 1)) {
                throw new IllegalArgumentException("Incorrect order of intervals, must be in ascending order");
            }
            StringBuilder text = new StringBuilder();
            index = unquote(template, relation + 1, "|", text) + 1;
            limits.add(limit);
            formats.add(text.toString());
        }
        choiceLimits = new double[limits.size()];
        for (int k = 0; k < choiceLimits.length; k++) {
            choiceLimits[k] = limits.get(k);
        }
        choiceFormats = formats.toArray(new String[0]);
    }

    private static double limitValue(String text) {
        if (text.equals("\u221E")) {
            return Double.POSITIVE_INFINITY;
        }
        if (text.equals("-\u221E")) {
            return Double.NEGATIVE_INFINITY;
        }
        return Double.parseDouble(text);
    }

    /**
     * Appends the chars from {@code index} to {@code text}, undoing quotes, and returns the index of the
     * first unquoted char that is in {@code ends}, or the length.
     */
    private static int unquote(String template, int index, String ends, StringBuilder text) {
        boolean quoted = false;
        while (index < template.length()) {
            char c = template.charAt(index);
            if (c == '\'') {
                // Two apostrophes are one, inside quotes or out; a single one opens or closes them.
                if (template.startsWith("'", index + 1)) {
                    text.append(c);
                    index++;
                } else {
                    quoted = !quoted;
                }
            } else if (!quoted && ends.indexOf(c) >= 0) {
                break;
            } else {
                text.append(c);
            }
            index++;
        }
        return index;
    }

    @Override
    public Object clone() {
        ChoiceFormat clone = (ChoiceFormat) super.clone();
        clone.choiceLimits = choiceLimits.clone();
        clone.choiceFormats = choiceFormats.clone();
        return clone;
    }

    @Override
    public boolean equals(Object object) {
        if (this == object) {
            return true;
        }
        // Nor is a subclass's instance equal to a ChoiceFormat, by probe (fixture MessageLeaks).
        if (object == null || getClass() != object.getClass()) {
            return false;
        }
        ChoiceFormat choice = (ChoiceFormat) object;
        return Arrays.equals(choiceLimits, choice.choiceLimits)
                && Arrays.equals(choiceFormats, choice.choiceFormats);
    }

    @Override
    public StringBuffer format(double value, StringBuffer buffer, FieldPosition field) {
        return buffer.append(chosen(value));
    }

    // brolgac: by probe, a long does not go through an override of format(double), whatever the
    // documentation says of this method (the fixture TextFormats).
    @Override
    public StringBuffer format(long value, StringBuffer buffer, FieldPosition field) {
        return buffer.append(chosen(value));
    }

    /** The format of the last limit that {@code value} reaches, or the first when it reaches none. */
    private String chosen(double value) {
        for (int i = choiceLimits.length - 1; i >= 0; i--) {
            if (choiceLimits[i] <= value) {
                return choiceFormats[i];
            }
        }
        return choiceFormats[0];
    }

    // brolgac: the arrays are copied in and out, by probe (fixture ChoiceArrays).
    public Object[] getFormats() {
        return choiceFormats.clone();
    }

    public double[] getLimits() {
        return choiceLimits.clone();
    }

    @Override
    public int hashCode() {
        int hashCode = 0;
        for (int i = 0; i < choiceLimits.length; i++) {
            long v = Double.doubleToLongBits(choiceLimits[i]);
            // setChoices takes a null text (fixture FormatNulls).
            hashCode += (int) (v ^ (v >>> 32)) + Objects.hashCode(choiceFormats[i]);
        }
        return hashCode;
    }

    public static final double nextDouble(double value) {
        if (value == Double.POSITIVE_INFINITY) {
            return value;
        }
        long bits;
        // Handle -0.0
        if (value == 0) {
            bits = 0;
        } else {
            bits = Double.doubleToLongBits(value);
        }
        return Double.longBitsToDouble(value < 0 ? bits - 1 : bits + 1);
    }

    public static double nextDouble(double value, boolean increment) {
        return increment ? nextDouble(value) : previousDouble(value);
    }

    // brolgac: the longest choice, then the first; an empty one never matches. A match of all that
    // is left ends the search, and no method of the position is called (fixture ChoiceParsing).
    @Override
    public Number parse(String string, ParsePosition position) {
        int offset = position.currentPosition;
        int longest = 0;
        double limit = Double.NaN;
        for (int i = 0; i < choiceFormats.length && (longest == 0 || offset + longest < string.length()); i++) {
            String choice = choiceFormats[i];
            if (string.startsWith(choice, offset) && choice.length() > longest) {
                longest = choice.length();
                limit = choiceLimits[i];
                position.currentPosition = offset + longest;
            }
        }
        if (longest == 0) {
            position.errorIndex = offset;
        }
        return limit;
    }

    public static final double previousDouble(double value) {
        if (value == Double.NEGATIVE_INFINITY) {
            return value;
        }
        long bits;
        // Handle 0.0
        if (value == 0) {
            bits = 0x8000000000000000L;
        } else {
            bits = Double.doubleToLongBits(value);
        }
        return Double.longBitsToDouble(value <= 0 ? bits + 1 : bits - 1);
    }

    public void setChoices(double[] limits, String[] formats) {
        MessageFormat.keepNewerTypes();
        choose(limits, formats);
    }

    private void choose(double[] limits, String[] formats) {
        if (limits.length != formats.length) {
            throw new IllegalArgumentException("Input arrays must be of the same length.");
        }
        choiceLimits = limits.clone();
        choiceFormats = formats.clone();
    }

    public String toPattern() {
        StringBuilder buffer = new StringBuilder();
        for (int i = 0; i < choiceLimits.length; i++) {
            if (i != 0) {
                buffer.append('|');
            }
            double value = choiceLimits[i];
            String previous = String.valueOf(previousDouble(value));
            String limit = String.valueOf(value);
            if (Double.isNaN(value) || Double.isInfinite(value)) {
                buffer.append(Double.isNaN(value) ? "NaN" : value > 0 ? "\u221E" : "-\u221E").append('<');
            } else if (previous.length() < limit.length()) {
                buffer.append(previous);
                buffer.append('<');
            } else {
                buffer.append(limit);
                buffer.append('#');
            }
            boolean quote = choiceFormats[i].chars().anyMatch(c -> "|#<\u2264".indexOf(c) >= 0);
            if (quote) {
                buffer.append('\'');
            }
            buffer.append(choiceFormats[i].replace("'", "''"));
            if (quote) {
                buffer.append('\'');
            }
        }
        return buffer.toString();
    }
}
