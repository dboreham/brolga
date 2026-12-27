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
 *  Changed by the brolgac project: renamed from TeaVM's TMessageFormat to java.text.MessageFormat,
 *  and possibly edited since. classlib/imported.toml records the upstream file and commit.
 */
package java.text;

import java.text.ParseException;
import java.time.format.DateTimeFormatter;
import java.time.format.FormatStyle;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Date;
import java.util.List;
import java.util.Iterator;
import java.util.Locale;
import java.util.Objects;

/*
 * brolgac: date, time, list and java.time elements build their subformats through a Subformats
 * object. The compiler sends a constructor, applyPattern or static format call with a constant
 * pattern to a __jrt entry (brolga-frontend's message_format.rs): the base Subformats when the
 * pattern has none of these elements, DateSubformats when it has only date or time. Every other
 * entry passes FullSubformats, except java.util.logging.Formatter's __jrtFormatLogMessage, which
 * passes LogSubformats. Each kind of formatting is linked only with the Subformats that builds it.
 * The constructors do not call applyPattern, which a subclass could override; the JDK's do not
 * either, by probe.
 */
public class MessageFormat extends Format {
    private Locale locale = Locale.getDefault(Locale.Category.FORMAT);
    transient private String[] strings;
    private int[] argumentNumbers;
    private Format[] formats;
    private int maxOffset;
    transient private int maxArgumentIndex;
    /** What builds the date subformats of a choice result's nested pattern. */
    private Subformats subformats;

    public MessageFormat(String template, Locale locale) {
        this.locale = locale;
        applyPattern(template, new FullSubformats());
    }

    public MessageFormat(String template) {
        applyPattern(template, new FullSubformats());
    }

    /** brolgac: {@code new MessageFormat(template)} with a constant date-free template. */
    MessageFormat(String template, Void dateFree) {
        applyPattern(template, new Subformats());
    }

    /** brolgac: {@code new MessageFormat(template, locale)} with a constant date-free template. */
    MessageFormat(String template, Locale locale, Void dateFree) {
        this.locale = locale;
        applyPattern(template, new Subformats());
    }

    /** brolgac: {@code new MessageFormat(template)} with date or time the only such elements. */
    MessageFormat(String template, Boolean dates) {
        applyPattern(template, new DateSubformats());
    }

    /** brolgac: the same with a locale. */
    MessageFormat(String template, Locale locale, Boolean dates) {
        this.locale = locale;
        applyPattern(template, new DateSubformats());
    }

    private MessageFormat(String template, Locale locale, Subformats subformats) {
        this.locale = locale;
        applyPattern(template, subformats);
    }

    public void applyPattern(String template) {
        applyPattern(template, new FullSubformats());
    }

    /** brolgac: {@code applyPattern(template)} with date or time the only such elements. */
    public void __jrtApplyDatePattern(String template) {
        applyPattern(template, new DateSubformats());
    }

    /** brolgac: {@code applyPattern(template)} with a constant date-free template. */
    public void __jrtApplyPattern(String template) {
        applyPattern(template, new Subformats());
    }

    private void applyPattern(String template, Subformats subformats) {
        int length = template.length();
        StringBuffer buffer = new StringBuffer();
        ParsePosition position = new ParsePosition(0);
        List<String> localStrings = new ArrayList<>();
        int argCount = 0;
        int[] args = new int[10];
        int maxArg = -1;
        List<Format> localFormats = new ArrayList<>();
        while (position.getIndex() < length) {
            if (Format.upTo(template, position, buffer, '{')) {
                // brolgac: elements are read whole and then split, to report the JDK's errors.
                int close = elementEnd(template, position.getIndex());
                String[] parts = splitElement(template.substring(position.getIndex(), close));
                position.setIndex(close + 1);
                int arg = ArgumentIndex.parse(parts[0]).value;
                localFormats.add(elementFormat(parts, subformats));
                if (argCount >= args.length) {
                    int[] newArgs = new int[args.length * 2];
                    System.arraycopy(args, 0, newArgs, 0, args.length);
                    args = newArgs;
                }
                args[argCount++] = arg;
                if (arg > maxArg) {
                    maxArg = arg;
                }
            }
            localStrings.add(buffer.toString());
            buffer.setLength(0);
        }
        this.strings = new String[localStrings.size()];
        for (int i = 0; i < localStrings.size(); i++) {
            this.strings[i] = localStrings.get(i);
        }
        argumentNumbers = args;
        this.formats = new Format[argCount];
        for (int i = 0; i < argCount; i++) {
            this.formats[i] = localFormats.get(i);
        }
        maxOffset = argCount - 1;
        maxArgumentIndex = maxArg;
        // Set with the formats, so a pattern that fails to parse leaves the old pair. A callback may
        // apply a pattern while a format still needs what the old one did (MessageReentry).
        if (this.subformats == null || subformats.rank() >= this.subformats.rank()) {
            this.subformats = subformats;
        }
    }

    @Override
    public Object clone() {
        MessageFormat clone = (MessageFormat) super.clone();
        Format[] array = new Format[formats.length];
        for (int i = formats.length; --i >= 0;) {
            if (formats[i] != null) {
                array[i] = (Format) formats[i].clone();
            }
        }
        clone.formats = array;
        return clone;
    }

    @Override
    public boolean equals(Object object) {
        if (this == object) {
            return true;
        }
        // A subclass's instance is not equal to a MessageFormat, by probe (fixture MessageLeaks).
        if (object == null || getClass() != object.getClass()) {
            return false;
        }
        MessageFormat format = (MessageFormat) object;
        if (maxOffset != format.maxOffset) {
            return false;
        }
        // Must use a loop since the lengths may be different due
        // to serialization cross-loading
        for (int i = 0; i <= maxOffset; i++) {
            if (argumentNumbers[i] != format.argumentNumbers[i]) {
                return false;
            }
        }
        // A custom format of this message is handed the other's subformats (MessageTransfer). Only a
        // setter brings one in, and it sets exposed; reading it here links no date formatting.
        if (exposed != null && !(format.subformats instanceof FullSubformats)) {
            format.subformats = exposed;
        }
        return Objects.equals(locale, format.locale)
                && Arrays.equals(strings, format.strings)
                && Arrays.equals(formats, format.formats);
    }

    @Override
    public AttributedCharacterIterator formatToCharacterIterator(Object object) {
        if (object == null) {
            throw new NullPointerException("arguments must not be null");
        }

        StringBuffer buffer = new StringBuffer();
        List<FieldContainer> fields = new ArrayList<>();

        // format the message, and find fields
        formatImpl((Object[]) object, buffer, new FieldPosition(0), fields);

        // create an AttributedString with the formatted buffer
        AttributedString as = new AttributedString(buffer.toString());

        // add TMessageFormat field attributes and values to the AttributedString
        for (FieldContainer fc : fields) {
            as.addAttribute(fc.attribute, fc.value, fc.start, fc.end);
        }

        // return the CharacterIterator from AttributedString
        return as.getIterator();
    }

    public final StringBuffer format(Object[] objects, StringBuffer buffer, FieldPosition field) {
        return formatImpl(objects, buffer, field, null);
    }

    private StringBuffer formatImpl(Object[] objects, StringBuffer buffer, FieldPosition position,
            List<FieldContainer> fields) {
        for (int i = 0; i <= maxOffset; i++) {
            buffer.append(strings[i]);
            int begin = buffer.length();
            // By probe (fixture TextFormats), a FieldPosition takes only the pattern's first
            // element, and only when its argument is there; a missing one has no field.
            FieldPosition asked = i == 0 ? position : null;
            if (objects == null || argumentNumbers[i] >= objects.length) {
                buffer.append('{');
                buffer.append(argumentNumbers[i]);
                buffer.append('}');
                continue;
            }
            Object arg = objects[argumentNumbers[i]];
            Format format = formats[i];
            if (format == null || arg == null) {
                if (arg instanceof Number) {
                    format = NumberFormat.getInstance(locale);
                } else if (arg instanceof Date date) {
                    // brolgac: asked of the date, so a program with no Date links no date formatting.
                    format = date.__jrtMessageFormat(locale);
                    arg = subformats.dateArgument(date);
                } else {
                    try {
                        buffer.append(arg);
                    } catch (UnsupportedOperationException e) {
                        throw subformats.argumentFailure(e);
                    }
                    handleArgumentField(begin, buffer.length(), argumentNumbers[i], asked, fields);
                    continue;
                }
            }
            if (format instanceof ChoiceFormat) {
                String result;
                try {
                    result = format.format(arg);
                } catch (UnsupportedOperationException e) {
                    throw subformats.argumentFailure(e);
                }
                if (result.indexOf('{') >= 0) {
                    // The nested message's fields are the element's too, and by probe the choice
                    // format is not asked for an iterator (fixture TextFormats).
                    MessageFormat nested = new MessageFormat(result, locale, subformats);
                    nested.formatImpl(objects, buffer, null, fields);
                    handleArgumentField(begin, buffer.length(), argumentNumbers[i], asked, fields);
                    continue;
                }
            }
            if (fields == null) {
                // By probe, the format gets a buffer of its own, and what it returns shows; a choice
                // format is asked a second time here, braces and all (fixture TextFormats).
                try {
                    buffer.append(format.format(arg));
                } catch (UnsupportedOperationException e) {
                    // Formatting a number runs the argument's own methods and nothing here that
                    // refuses; a date can be refused by the library, for data it lacks.
                    throw arg instanceof Number ? subformats.argumentFailure(e) : e;
                }
                handleArgumentField(begin, buffer.length(), argumentNumbers[i], asked, fields);
            } else {
                // For an iterator, by probe, the element takes the text and the attributes of the
                // format's own iterator, and format() is not asked (fixture TextFormats).
                AttributedCharacterIterator shown = format.formatToCharacterIterator(arg);
                // By probe, an iterator that is empty or starts with U+FFFF adds nothing, and a later
                // U+FFFF is text like any other.
                if (shown.first() != CharacterIterator.DONE) {
                    for (int at = shown.getBeginIndex(); at < shown.getEndIndex(); at++) {
                        buffer.append(shown.setIndex(at));
                    }
                    addAttributes(shown, begin, fields);
                    handleArgumentField(begin, buffer.length(), argumentNumbers[i], asked, fields);
                }
            }
        }
        if (maxOffset + 1 < strings.length) {
            buffer.append(strings[maxOffset + 1]);
        }
        return buffer;
    }

    private void handleArgumentField(int begin, int end, int argnumber, FieldPosition position,
            List<FieldContainer> fields) {
        if (fields != null) {
            // An argument that shows nothing has no field, and an attribute cannot span nothing.
            if (begin < end) {
                fields.add(new FieldContainer(begin, end, Field.ARGUMENT, argnumber));
            }
        } else {
            if (position != null && position.getFieldAttribute() == Field.ARGUMENT) {
                position.setBeginIndex(begin);
                position.setEndIndex(end);
            }
        }
    }

    /**
     * An inner class to store attributes, values, start and end indices.
     * Instances of this inner class are used as elements for the fields vector
     */
    static class FieldContainer {
        int start;
        int end;
        AttributedCharacterIterator.Attribute attribute;
        Object value;

        FieldContainer(int start, int end, AttributedCharacterIterator.Attribute attribute, Object value) {
            this.start = start;
            this.end = end;
            this.attribute = attribute;
            this.value = value;
        }
    }

    /** Adds the runs of {@code iterator}, whose text is in the message from {@code begin} on. */
    private void addAttributes(AttributedCharacterIterator iterator, int begin, List<FieldContainer> fields) {
        // The iterator may be a slice, and may be handed over at any position.
        int shift = begin - iterator.getBeginIndex();
        iterator.setIndex(iterator.getBeginIndex());
        while (iterator.getIndex() != iterator.getEndIndex()) {
            int start = iterator.getRunStart();
            int end = iterator.getRunLimit();

            Iterator<AttributedCharacterIterator.Attribute> iter = iterator.getAttributes().keySet().iterator();
            while (iter.hasNext()) {
                AttributedCharacterIterator.Attribute attribute = iter.next();
                Object value = iterator.getAttribute(attribute);
                fields.add(new FieldContainer(shift + start, shift + end, attribute, value));
            }
            iterator.setIndex(end);
        }
    }

    @Override
    public final StringBuffer format(Object object, StringBuffer buffer, FieldPosition field) {
        return format((Object[]) object, buffer, field);
    }

    public static String format(String template, Object... objects) {
        return new MessageFormat(template).format(objects, new StringBuffer(), new FieldPosition(0)).toString();
    }

    /** brolgac: {@code format(template, objects)} with a constant date-free template. */
    public static String __jrtFormat(String template, Object... objects) {
        return new MessageFormat(template, (Void) null).format(objects, new StringBuffer(), new FieldPosition(0))
                .toString();
    }

    /** brolgac: {@code format(template, objects)} with date or time the only such elements. */
    public static String __jrtFormatDates(String template, Object... objects) {
        return new MessageFormat(template, (Boolean) null).format(objects, new StringBuffer(), new FieldPosition(0))
                .toString();
    }

    /**
     * brolgac: {@code format(template, objects)} for a log message, which is read at run time but
     * should not link date or list formatting into every program that logs. A date, time, list or
     * java.time element throws {@code UnsupportedOperationException}; a plain element given a
     * {@code Date} still formats it.
     */
    public static String __jrtFormatLogMessage(String template, Object... objects) {
        return new MessageFormat(template, Locale.getDefault(Locale.Category.FORMAT), new LogSubformats())
                .format(objects, new StringBuffer(), new FieldPosition(0)).toString();
    }

    /**
     * brolgac: a subformat that leaves this object can be changed, such as a choice format given a
     * pattern with a date or list element, so the nested patterns may need more from then on.
     */
    private void exposeSubformats() {
        if (exposed == null) {
            exposed = new ExposedSubformats();
        }
        if (!(subformats instanceof FullSubformats)) {
            subformats = exposed;
        }
    }

    /** brolgac: set once a subformat has entered or left a message by a setter or a getter. */
    private static Subformats exposed;

    public Format[] getFormats() {
        exposeSubformats();
        return formats.clone();
    }

    public Format[] getFormatsByArgumentIndex() {
        exposeSubformats();
        Format[] answer = new Format[maxArgumentIndex + 1];
        for (int i = 0; i < maxOffset + 1; i++) {
            answer[argumentNumbers[i]] = formats[i];
        }
        return answer;
    }

    public void setFormatByArgumentIndex(int argIndex, Format format) {
        exposeSubformats();
        for (int i = 0; i < maxOffset + 1; i++) {
            if (argumentNumbers[i] == argIndex) {
                formats[i] = format;
            }
        }
    }

    public void setFormatsByArgumentIndex(Format[] formats) {
        exposeSubformats();
        for (int j = 0; j < formats.length; j++) {
            for (int i = 0; i < maxOffset + 1; i++) {
                if (argumentNumbers[i] == j) {
                    this.formats[i] = formats[j];
                }
            }
        }
    }

    public Locale getLocale() {
        return locale;
    }

    public Object[] parse(String string) throws ParseException {
        ParsePosition position = new ParsePosition(0);
        Object[] result = parse(string, position);
        if (position.getIndex() == 0) {
            throw new ParseException("MessageFormat parse error!", position.getErrorIndex());
        }
        return result;
    }

    public Object[] parse(String string, ParsePosition position) {
        if (string == null) {
            return new Object[0];
        }
        ParsePosition internalPos = new ParsePosition(0);
        // The fields, not the methods: an override never runs, by probe (fixture MessageReentry).
        int offset = position.currentPosition;
        Object[] result = new Object[maxArgumentIndex + 1];
        for (int i = 0; i <= maxOffset; i++) {
            String sub = strings[i];
            if (!string.startsWith(sub, offset)) {
                position.errorIndex = offset;
                return null;
            }
            offset += sub.length();
            Object parse;
            Format format = formats[i];
            if (format == null) {
                // With no text up to the next element, the argument takes the rest (MessageParsing).
                int next = string.length();
                if (i + 1 < strings.length && !strings[i + 1].isEmpty()) {
                    next = string.indexOf(strings[i + 1], offset);
                    if (next == -1) {
                        position.errorIndex = offset;
                        return null;
                    }
                }
                String text = string.substring(offset, next);
                offset = next;
                // What format() writes for a missing argument sets nothing (MessageParsing).
                if (text.equals("{" + argumentNumbers[i] + "}")) {
                    continue;
                }
                parse = text;
            } else {
                internalPos.setIndex(offset);
                parse = format.parseObject(string, internalPos);
                // As the documentation has it, a failure leaves the index; the error index does not
                // tell (MessageParsePositions).
                if (internalPos.getIndex() == offset) {
                    position.errorIndex = offset;
                    return null;
                }
                offset = internalPos.getIndex();
            }
            result[argumentNumbers[i]] = parse;
        }
        if (maxOffset + 1 < strings.length) {
            String sub = strings[maxOffset + 1];
            if (!string.startsWith(sub, offset)) {
                position.errorIndex = offset;
                return null;
            }
            offset += sub.length();
        }
        position.currentPosition = offset;
        return result;
    }

    @Override
    public Object parseObject(String string, ParsePosition position) {
        return parse(string, position);
    }

    /** The index of the '}' that closes the element starting at `start`, skipping quotes and nested braces. */
    private static int elementEnd(String template, int start) {
        int depth = 1;
        boolean quoted = false;
        for (int i = start; i < template.length(); i++) {
            char c = template.charAt(i);
            if (c == '\'') {
                quoted = !quoted;
            } else if (!quoted && c == '{') {
                depth++;
            } else if (!quoted && c == '}' && --depth == 0) {
                return i;
            }
        }
        throw new IllegalArgumentException("Unmatched braces in the pattern.");
    }

    /** Splits an element into its argument, type and style at the first two top-level commas. */
    private static String[] splitElement(String element) {
        List<String> parts = new ArrayList<>();
        int depth = 0;
        boolean quoted = false;
        int start = 0;
        for (int i = 0; i < element.length() && parts.size() < 2; i++) {
            char c = element.charAt(i);
            if (c == '\'') {
                quoted = !quoted;
            } else if (!quoted && c == '{') {
                depth++;
            } else if (!quoted && c == '}') {
                depth--;
            } else if (!quoted && depth == 0 && c == ',') {
                parts.add(element.substring(start, i));
                start = i + 1;
            }
        }
        parts.add(element.substring(start));
        return parts.toArray(new String[0]);
    }

    /** The number that opens a format element: which argument the element shows. */
    private static final class ArgumentIndex {
        /** One more than the largest index a pattern may name, found by probe. */
        private static final int LIMIT = 10_000;

        final int value;

        /** Refuses a number that no argument can have, or that is past the limit. */
        private ArgumentIndex(int value) {
            if (value < 0) {
                throw new IllegalArgumentException("negative argument number: " + value);
            }
            if (value >= LIMIT) {
                throw new IllegalArgumentException(value + " exceeds the ArgumentIndex implementation limit");
            }
            this.value = value;
        }

        /** The index {@code text} spells; a text that is no {@code int} is refused with its cause. */
        static ArgumentIndex parse(String text) {
            try {
                return new ArgumentIndex(Integer.parseInt(text));
            } catch (NumberFormatException e) {
                throw new IllegalArgumentException("can't parse argument number: " + text, e);
            }
        }
    }

    private Format elementFormat(String[] parts, Subformats subformats) {
        if (parts.length == 1) {
            return null;
        }
        String type = parts[1].trim();
        String untrimmed = parts.length > 2 ? parts[2] : "";
        String style = untrimmed.trim();
        // Keywords match upper-cased, by probe (fixture MessageTypes).
        String keyword = type.toUpperCase(Locale.ROOT);
        switch (keyword) {
            case "":
                return null;
            case "NUMBER":
                switch (style.toUpperCase(Locale.ROOT)) {
                    case "":
                        return NumberFormat.getInstance(locale);
                    case "CURRENCY":
                        return NumberFormat.getCurrencyInstance(locale);
                    case "PERCENT":
                        return NumberFormat.getPercentInstance(locale);
                    case "INTEGER":
                        return NumberFormat.getIntegerInstance(locale);
                    case "COMPACT_SHORT":
                    case "COMPACT_LONG":
                        // CompactNumberFormat is not in the library (fixture MessageCompact).
                        throw new UnsupportedOperationException(
                                style.toLowerCase(Locale.ROOT) + " number style in MessageFormat");
                    default:
                        // A pattern keeps its blanks (fixture MessagePatterns).
                        return new DecimalFormat(untrimmed, DecimalFormatSymbols.getInstance(locale));
                }
            case "CHOICE":
                try {
                    return new ChoiceFormat(untrimmed, (Void) null);
                } catch (IllegalArgumentException e) {
                    throw new IllegalArgumentException("Choice pattern incorrect: " + style, e);
                }
            case "DATE":
            case "TIME":
                // A custom pattern keeps its blanks; only the style keywords are matched trimmed.
                return subformats.date(keyword.equals("DATE"), untrimmed, locale);
            default:
                if (!isNewerType(keyword)) {
                    throw new IllegalArgumentException("unknown format type: " + type);
                }
                return subformats.newer(keyword, untrimmed, locale);
        }
    }

    public void setFormat(int offset, Format format) {
        exposeSubformats();
        formats[offset] = format;
    }

    public void setFormats(Format[] formats) {
        exposeSubformats();
        int min = this.formats.length;
        if (formats.length < min) {
            min = formats.length;
        }
        for (int i = 0; i < min; i++) {
            this.formats[i] = formats[i];
        }
    }

    // The documentation keeps the subformats that are there (fixture MessageSetLocale).
    public void setLocale(Locale locale) {
        this.locale = locale;
    }

    private String decodeDecimalFormat(StringBuffer buffer, Format format) {
        buffer.append(",number");
        if (format.equals(NumberFormat.getNumberInstance(locale))) {
            // Empty block
        } else if (format.equals(NumberFormat.getIntegerInstance(locale))) {
            buffer.append(",integer");
        } else if (format.equals(NumberFormat.getCurrencyInstance(locale))) {
            buffer.append(",currency");
        } else if (format.equals(NumberFormat.getPercentInstance(locale))) {
            buffer.append(",percent");
        } else {
            buffer.append(',');
            return ((DecimalFormat) format).toPattern();
        }
        return null;
    }

    public String toPattern() {
        StringBuffer buffer = new StringBuffer();
        for (int i = 0; i <= maxOffset; i++) {
            appendText(buffer, strings[i]);
            buffer.append('{');
            buffer.append(argumentNumbers[i]);
            Format format = formats[i];
            String pattern = null;
            if (format instanceof ChoiceFormat) {
                buffer.append(",choice,");
                pattern = ((ChoiceFormat) format).toPattern();
            } else if (format instanceof DecimalFormat) {
                pattern = decodeDecimalFormat(buffer, format);
            } else if (format != null) {
                pattern = format.messageElement(buffer, locale);
            }
            if (pattern != null) {
                appendStyle(buffer, pattern);
            }
            buffer.append('}');
        }
        if (maxOffset + 1 < strings.length) {
            appendText(buffer, strings[maxOffset + 1]);
        }
        return buffer.toString();
    }

    /** Appends literal text so that it reads back as the same text. */
    private static void appendText(StringBuffer buffer, String text) {
        QuotedPattern pattern = new QuotedPattern();
        pattern.addText(text);
        pattern.writeTo(buffer);
    }

    /** Appends a subformat's pattern so that it reads back as the same pattern. */
    private static void appendStyle(StringBuffer buffer, String style) {
        QuotedPattern pattern = new QuotedPattern();
        pattern.addSubformatPattern(style);
        pattern.writeTo(buffer);
    }

    // brolgac: from toPattern, as documented. It needs a locale; without one the JVM's hash is that
    // of the literal texts (fixture FormatNulls).
    @Override
    public int hashCode() {
        return locale == null ? String.join("", strings).hashCode() : toPattern().hashCode();
    }

    /** The text of the JVM's (fixture MessagePatterns); a locale with no display name here shows its id. */
    @Override
    public String toString() {
        String name = null;
        if (locale != null) {
            try {
                name = '"' + locale.getDisplayName() + '"';
            } catch (UnsupportedOperationException e) {
                name = '"' + locale.toString() + '"';
            }
        }
        return "MessageFormat [locale: " + name + ", pattern: \"" + toPattern() + "\"]\n";
    }

    /**
     * brolgac: builds the subformats of date and time elements. This base builds none: it is
     * passed only for a pattern the compiler found has no such element, nested patterns included,
     * and a message whose subformats can be changed gets another (see exposeSubformats).
     */
    static class Subformats {
        /** A higher rank builds every element a lower one does. */
        int rank() {
            return 0;
        }

        Format date(boolean date, String style, Locale locale) {
            throw new AssertionError("a date element in a date-free message");
        }

        /** The format of a list or java.time element. */
        Format newer(String type, String style, Locale locale) {
            throw new AssertionError("a list or java.time element where none can be");
        }

        /** What a date format is given for {@code date}. */
        Object dateArgument(Date date) {
            return date;
        }

        /** What a format call throws when an argument's own code throws {@code e}. */
        RuntimeException argumentFailure(UnsupportedOperationException e) {
            return e;
        }
    }

    /** brolgac: builds no date subformats for a log message's pattern, and says so. */
    static final class LogSubformats extends Subformats {
        @Override
        Format date(boolean date, String style, Locale locale) {
            throw new UnsupportedOperationException(
                    (date ? "date" : "time") + " elements in log messages; format the date before logging it");
        }

        @Override
        Format newer(String type, String style, Locale locale) {
            throw new UnsupportedOperationException(
                    type.toLowerCase(Locale.ROOT) + " elements in log messages; format the value before logging it");
        }

        /**
         * Reads the date's time here, where an {@code UnsupportedOperationException} is known to be the
         * program's own and not the library's (fixture MessageLoggingDate).
         */
        @Override
        Object dateArgument(Date date) {
            try {
                return date.__jrtCopy();
            } catch (UnsupportedOperationException e) {
                throw argumentFailure(e);
            }
        }

        /**
         * A log's formatter lets the library's own refusals through and answers any other failure
         * with the message as it is, so the argument's exception must not look like a refusal.
         */
        @Override
        RuntimeException argumentFailure(UnsupportedOperationException e) {
            // With a message of its own: taking one from the cause would run the program's toString().
            return new IllegalArgumentException("a log message's argument failed", e);
        }
    }

    /** brolgac: builds date and time subformats as the MessageFormat API docs specify. */
    static class DateSubformats extends Subformats {
        @Override
        int rank() {
            return 1;
        }

        @Override
        Format date(boolean date, String style, Locale locale) {
            int named;
            switch (style.trim().toUpperCase(Locale.ROOT)) {
                case "":
                    named = DateFormat.DEFAULT;
                    break;
                case "SHORT":
                    named = DateFormat.SHORT;
                    break;
                case "MEDIUM":
                    named = DateFormat.MEDIUM;
                    break;
                case "LONG":
                    named = DateFormat.LONG;
                    break;
                case "FULL":
                    named = DateFormat.FULL;
                    break;
                default:
                    return new SimpleDateFormat(style, locale);
            }
            return date ? DateFormat.getDateInstance(named, locale) : DateFormat.getTimeInstance(named, locale);
        }
    }

    /** brolgac: the subformats of a pattern that is not a constant, which may name any type. */
    static final class FullSubformats extends DateSubformats {
        /** A choice format taken from such a message may be set in any other (MessageTransfer). */
        FullSubformats() {
            keepNewerTypes();
        }

        @Override
        int rank() {
            return 3;
        }

        @Override
        Format newer(String type, String style, Locale locale) {
            return new NewerFormats().create(type, style, locale);
        }
    }

    /**
     * brolgac: the subformats of a constant-pattern message once its subformats are exposed. A
     * list or java.time element can then only come from a choice format that the program made or
     * changed, or that left a message which builds them; either sets programTypes.
     */
    static final class ExposedSubformats extends DateSubformats {
        @Override
        int rank() {
            return 2;
        }

        @Override
        Format newer(String type, String style, Locale locale) {
            NewerTypes types = programTypes;
            return types != null ? types.create(type, style, locale) : super.newer(type, style, locale);
        }
    }

    /** brolgac: set where a choice format may come to hold a list or java.time element. */
    private static NewerTypes programTypes;

    static void keepNewerTypes() {
        if (programTypes == null) {
            programTypes = new NewerFormats();
        }
    }

    /** brolgac: builds the format of a list or java.time element. */
    interface NewerTypes {
        Format create(String type, String style, Locale locale);
    }

    /** brolgac: the list and java.time formats of the MessageFormat API docs' table. */
    static final class NewerFormats implements NewerTypes {
        @Override
        public Format create(String type, String style, Locale locale) {
            switch (type) {
                case "LIST":
                    ListFormat.Type kind = switch (style.trim().toUpperCase(Locale.ROOT)) {
                        case "" -> ListFormat.Type.STANDARD;
                        case "OR" -> ListFormat.Type.OR;
                        case "UNIT" -> ListFormat.Type.UNIT;
                        // The style as written, blanks included (fixture MessageTypes).
                        default -> throw new IllegalArgumentException("Unexpected modifier for List: " + style);
                    };
                    return ListFormat.getInstance(locale, kind, ListFormat.Style.FULL);
                case "DTF_DATE":
                case "DTF_TIME":
                case "DTF_DATETIME":
                    return localized(type, style, locale).toFormat();
                default:
                    return predefined(type).toFormat();
            }
        }

        private static DateTimeFormatter localized(String type, String style, Locale locale) {
            FormatStyle named = switch (style.trim().toUpperCase(Locale.ROOT)) {
                case "", "MEDIUM" -> FormatStyle.MEDIUM;
                case "SHORT" -> FormatStyle.SHORT;
                case "LONG" -> FormatStyle.LONG;
                case "FULL" -> FormatStyle.FULL;
                default -> null;
            };
            if (named == null) {
                return DateTimeFormatter.ofPattern(style, locale);
            }
            DateTimeFormatter formatter = switch (type) {
                case "DTF_DATE" -> DateTimeFormatter.ofLocalizedDate(named);
                case "DTF_TIME" -> DateTimeFormatter.ofLocalizedTime(named);
                default -> DateTimeFormatter.ofLocalizedDateTime(named);
            };
            return formatter.withLocale(locale);
        }

        private static DateTimeFormatter predefined(String type) {
            return switch (type) {
                case "BASIC_ISO_DATE" -> DateTimeFormatter.BASIC_ISO_DATE;
                case "ISO_LOCAL_DATE" -> DateTimeFormatter.ISO_LOCAL_DATE;
                case "ISO_OFFSET_DATE" -> DateTimeFormatter.ISO_OFFSET_DATE;
                case "ISO_DATE" -> DateTimeFormatter.ISO_DATE;
                case "ISO_LOCAL_TIME" -> DateTimeFormatter.ISO_LOCAL_TIME;
                case "ISO_OFFSET_TIME" -> DateTimeFormatter.ISO_OFFSET_TIME;
                case "ISO_TIME" -> DateTimeFormatter.ISO_TIME;
                case "ISO_LOCAL_DATE_TIME" -> DateTimeFormatter.ISO_LOCAL_DATE_TIME;
                case "ISO_OFFSET_DATE_TIME" -> DateTimeFormatter.ISO_OFFSET_DATE_TIME;
                case "ISO_ZONED_DATE_TIME" -> DateTimeFormatter.ISO_ZONED_DATE_TIME;
                case "ISO_DATE_TIME" -> DateTimeFormatter.ISO_DATE_TIME;
                case "ISO_ORDINAL_DATE" -> DateTimeFormatter.ISO_ORDINAL_DATE;
                case "ISO_WEEK_DATE" -> DateTimeFormatter.ISO_WEEK_DATE;
                case "ISO_INSTANT" -> DateTimeFormatter.ISO_INSTANT;
                default -> DateTimeFormatter.RFC_1123_DATE_TIME;
            };
        }
    }

    /** Whether an upper-cased element type is list or one of the java.time types. */
    private static boolean isNewerType(String type) {
        return switch (type) {
            case "LIST", "DTF_DATE", "DTF_TIME", "DTF_DATETIME", "BASIC_ISO_DATE", "ISO_LOCAL_DATE",
                    "ISO_OFFSET_DATE", "ISO_DATE", "ISO_LOCAL_TIME", "ISO_OFFSET_TIME", "ISO_TIME",
                    "ISO_LOCAL_DATE_TIME", "ISO_OFFSET_DATE_TIME", "ISO_ZONED_DATE_TIME", "ISO_DATE_TIME",
                    "ISO_ORDINAL_DATE", "ISO_WEEK_DATE", "ISO_INSTANT", "RFC_1123_DATE_TIME" -> true;
            default -> false;
        };
    }

    public static class Field extends Format.Field {
        public static final Field ARGUMENT = new Field("message argument field");

        protected Field(String fieldName) {
            super(fieldName);
        }
    }
}
