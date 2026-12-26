/*
 *  Copyright 2013 Alexey Andreev.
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
 *  Changed by the brolgac project: renamed from TeaVM's TCharSequence to java.lang.CharSequence,
 *  and possibly edited since. classlib/imported.toml records the upstream file and commit.
 */
package java.lang;

import java.util.Objects;
import java.util.stream.IntStream;

public interface CharSequence {
    int length();

    char charAt(int index);

    default boolean isEmpty() {
        return length() == 0;
    }

    CharSequence subSequence(int start, int end);

    // brolgac: the stream classes behind chars() and codePoints() live in jstdlib.
    default IntStream chars() {
        return IntStream.__jrtChars(this);
    }

    default IntStream codePoints() {
        return IntStream.__jrtCodePoints(this);
    }

    @Override
    String toString();

    default void getChars(int srcBegin, int srcEnd, char[] dst, int dstBegin) {
        Objects.checkFromToIndex(srcBegin, srcEnd, length());
        int count = srcEnd - srcBegin;
        // The destination's message is checkIndex's on the last start that fits: probe LibraryRewrite
        // prints "Index 4 out of bounds for length 4" for 3 chars at 4 of a char[6].
        Objects.checkIndex(dstBegin, dst.length - count + 1);
        for (int i = 0; i < count; ++i) {
            dst[dstBegin + i] = charAt(srcBegin + i);
        }
    }

    static int compare(CharSequence cs1, CharSequence cs2) {
        if (cs1 == cs2) {
            return 0;
        }
        int length = Math.min(cs1.length(), cs2.length());
        for (int i = 0; i < length; ++i) {
            char a = cs1.charAt(i);
            char b = cs2.charAt(i);
            if (a != b) {
                return a - b;
            }
        }
        return cs1.length() - cs2.length();
    }
}
