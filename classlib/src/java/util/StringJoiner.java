/*
 *  Copyright 2026 Alexey Andreev.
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
 *  Changed by the brolgac project: renamed from TeaVM's TStringJoiner to java.util.StringJoiner,
 *  and possibly edited since. classlib/imported.toml records the upstream file and commit.
 */
package java.util;

import java.util.ArrayList;
import java.util.List;

public final class StringJoiner {
    private final String delimiter;
    private final String prefix;
    private final String suffix;
    private List<String> elements = new ArrayList<>();
    private int length;
    private String value;

    public StringJoiner(CharSequence delimiter) {
        this(delimiter, "", "");
    }

    public StringJoiner(CharSequence delimiter, CharSequence prefix, CharSequence suffix) {
        // By probe, all three are looked at before any is asked for its text.
        var refusal = firstMissing(prefix, delimiter, suffix);
        if (refusal != null) {
            throw new NullPointerException(refusal);
        }
        // One asking each, in the JVM's order. The arguments may be one object that changes its answer.
        var opening = prefix.toString();
        var between = delimiter.toString();
        var closing = suffix.toString();
        // A text may be null. A prefix or suffix fails here, a delimiter only where a second element needs it.
        length = longer(opening.length(), closing.length());
        this.prefix = opening;
        this.delimiter = between;
        this.suffix = closing;
    }

    /** The refusal that names the first null argument, or null when there is none. */
    private static String firstMissing(CharSequence prefix, CharSequence delimiter, CharSequence suffix) {
        if (prefix == null) {
            return "The prefix must not be null";
        }
        if (delimiter == null) {
            return "The delimiter must not be null";
        }
        return suffix == null ? "The suffix must not be null" : null;
    }

    /** {@code length} with {@code more} chars added, which by probe may reach MAX_VALUE and no further. */
    private static int longer(int length, int more) {
        if (more > Integer.MAX_VALUE - length) {
            throw new OutOfMemoryError("Requested array size exceeds VM limit");
        }
        return length + more;
    }

    public StringJoiner setEmptyValue(CharSequence emptyValue) {
        Objects.requireNonNull(emptyValue, "The empty value must not be null");
        // By probe, asked for its text even when there are elements. The asking comes first: it runs the
        // program's code, which may add one.
        var text = emptyValue.toString();
        if (elements.isEmpty()) {
            // A null text takes an earlier empty value back.
            value = text;
            length = text == null ? prefix.length() + suffix.length() : text.length();
        }
        return this;
    }

    public StringJoiner add(CharSequence newElement) {
        var elem = String.valueOf(newElement);
        // Before anything changes, so that an element that does not fit leaves the joiner as it was.
        var before = elements.isEmpty() ? prefix.length() + suffix.length() : longer(length, delimiter.length());
        length = longer(before, elem.length());
        value = null;
        elements.add(elem);
        return this;
    }

    public StringJoiner merge(StringJoiner other) {
        if (other.elements.isEmpty()) {
            return this;
        }
        // Not from the delimiter's length: by probe, one element merges though the delimiter's text is null.
        var chars = new char[other.length - other.prefix.length() - other.suffix.length()];
        other.toCharArray(chars, 0);
        return add(new String(chars));
    }

    @Override
    public String toString() {
        if (value == null) {
            var chars = new char[length];
            prefix.getChars(0, prefix.length(), chars, 0);
            var pos = prefix.length();
            if (!elements.isEmpty()) {
               pos = toCharArray(chars, pos);
            }
            suffix.getChars(0, suffix.length(), chars, pos);
            value = new String(chars);
        }
        return value;
    }

    private int toCharArray(char[] chars, int pos) {
        var first = elements.get(0);
        first.getChars(0, first.length(), chars, pos);
        pos += first.length();
        for (var i = 1; i < elements.size(); ++i) {
            var elem = elements.get(i);
            delimiter.getChars(0, delimiter.length(), chars, pos);
            pos += delimiter.length();
            elem.getChars(0, elem.length(), chars, pos);
            pos += elem.length();
        }
        return pos;
    }

    public int length() {
        return length;
    }
}
