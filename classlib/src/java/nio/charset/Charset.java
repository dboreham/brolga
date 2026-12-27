/*
 *  Copyright 2015 Alexey Andreev.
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
 *  Changed by the brolgac project: renamed from TeaVM's TCharset to java.nio.charset.Charset,
 *  and possibly edited since. classlib/imported.toml records the upstream file and commit.
 */
package java.nio.charset;

import java.util.*;
import java.nio.ByteBuffer;
import java.nio.CharBuffer;
import brolga.internal.StartupProperties;

public abstract class Charset implements Comparable<Charset> {
    private String canonicalName;
    private String[] aliases;
    private Set<String> aliasSet;

    protected Charset(String canonicalName, String[] aliases) {
        checkCanonicalName(canonicalName);
        // brolgac: a null alias array means no aliases, as on the JVM.
        if (aliases == null) {
            aliases = new String[0];
        }
        for (String alias : aliases) {
            checkCanonicalName(alias);
        }
        this.canonicalName = canonicalName;
        this.aliases = aliases.clone();
    }

    private static void checkCanonicalName(String name) {
        if (name.isEmpty()) {
            throw new IllegalCharsetNameException(name);
        }
        if (!isValidCharsetStart(name.charAt(0))) {
            throw new IllegalCharsetNameException(name);
        }
        for (int i = 1; i < name.length(); ++i) {
            char c = name.charAt(i);
            switch (c) {
                case '-':
                case '+':
                case '.':
                case ':':
                case '_':
                    break;
                default:
                    if (!isValidCharsetStart(c)) {
                        throw new IllegalCharsetNameException(name);
                    }
                    break;
            }
        }
    }

    private static boolean isValidCharsetStart(char c) {
        return c >= '0' && c <= '9' || c >= 'a' && c <= 'z' || c >= 'A' && c <= 'Z';
    }

    // brolgac: names resolve through each charset's aliases, ignoring case.
    private static Charset lookup(String charsetName) {
        if (charsetName == null) {
            throw new IllegalArgumentException("Null charset name");
        }
        checkCanonicalName(charsetName);
        String name = lowerAscii(charsetName);
        Charset charset = Charsets.value.get(name);
        return charset != null ? charset : Utf32Names.value.get(name);
    }

    // brolgac: the key a name is looked up by. A legal charset name is ASCII, and a property value
    // that is not selects nothing (fixture CharsetProperties). String.toLowerCase would link the
    // character tables.
    private static String lowerAscii(String name) {
        char[] chars = name.toCharArray();
        for (int i = 0; i < chars.length; i++) {
            if (chars[i] >= 'A' && chars[i] <= 'Z') {
                chars[i] += 'a' - 'A';
            }
        }
        return new String(chars);
    }

    // brolgac: the charset a system property selects, for the default charset and for IO's
    // input, or null when the name is none of them. The UTF-32 charsets are not among them, so
    // a program that reads text in the default charset links no UTF-32 code.
    public static Charset __jrtPropertyCharset(String name) {
        return name == null ? null : Charsets.value.get(lowerAscii(name));
    }

    public static Charset forName(String charsetName) {
        Charset charset = lookup(charsetName);
        if (charset == null) {
            throw new UnsupportedCharsetException(charsetName);
        }
        return charset;
    }

    public static Charset forName(String charsetName, Charset fallback) {
        try {
            Charset charset = lookup(charsetName);
            return charset != null ? charset : fallback;
        } catch (IllegalCharsetNameException illegal) {
            return fallback;
        }
    }

    public static boolean isSupported(String charsetName) {
        return lookup(charsetName) != null;
    }

    // brolgac: only the charsets this library implements are available.
    public static SortedMap<String, Charset> availableCharsets() {
        SortedMap<String, Charset> map = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
        for (Charset charset : Charsets.value.values()) {
            map.put(charset.name(), charset);
        }
        for (Charset charset : Utf32Names.value.values()) {
            map.put(charset.name(), charset);
        }
        return Collections.unmodifiableSortedMap(map);
    }

    private static Charset defaultCharset;

    // brolgac: the default is the charset the file.encoding property named at startup, as
    // -Dfile.encoding sets it, and UTF-8 when that names none a property can select.
    public static Charset defaultCharset() {
        if (defaultCharset == null) {
            Charset named = __jrtPropertyCharset(StartupProperties.fileEncoding());
            defaultCharset = named != null ? named : StandardCharsets.UTF_8;
        }
        return defaultCharset;
    }

    public final String name() {
        return canonicalName;
    }

    public final Set<String> aliases() {
        if (aliasSet == null) {
            aliasSet = new HashSet<>();
            for (String alias : aliases) {
                aliasSet.add(alias);
            }
            aliasSet = Collections.unmodifiableSet(aliasSet);
        }
        return aliasSet;
    }

    public String displayName() {
        return canonicalName;
    }

    public String displayName(Locale locale) {
        return canonicalName;
    }

    public final boolean isRegistered() {
        return !canonicalName.startsWith("X-") && !canonicalName.startsWith("x-");
    }

    public abstract boolean contains(Charset cs);

    public abstract CharsetDecoder newDecoder();

    public abstract CharsetEncoder newEncoder();

    public boolean canEncode() {
        return true;
    }

    public final CharBuffer decode(ByteBuffer bb) {
        try {
            return newDecoder()
                    .onMalformedInput(CodingErrorAction.REPLACE)
                    .onUnmappableCharacter(CodingErrorAction.REPLACE)
                    .decode(bb);
        } catch (CharacterCodingException e) {
            throw new AssertionError("Should never been thrown", e);
        }
    }

    public final ByteBuffer encode(CharBuffer cb) {
        try {
            return newEncoder()
                    .onMalformedInput(CodingErrorAction.REPLACE)
                    .onUnmappableCharacter(CodingErrorAction.REPLACE)
                    .encode(cb);
        } catch (CharacterCodingException e) {
            throw new AssertionError("Should never been thrown", e);
        }
    }

    public final ByteBuffer encode(String str) {
        return encode(CharBuffer.wrap(str));
    }

    @Override
    public final int compareTo(Charset that) {
        return canonicalName.compareToIgnoreCase(that.canonicalName);
    }

    @Override
    public final boolean equals(Object ob) {
        return ob instanceof Charset other && canonicalName.equals(other.canonicalName);
    }

    @Override
    public final int hashCode() {
        return canonicalName.hashCode();
    }

    @Override
    public final String toString() {
        return canonicalName;
    }

    static class Charsets {
        private static final Map<String, Charset> value = new HashMap<>();

        static {
            Charset[] charsets = { StandardCharsets.UTF_8, StandardCharsets.US_ASCII,
                    StandardCharsets.ISO_8859_1, brolga.internal.SingleByteCharset.ISO_8859_15,
                    StandardCharsets.UTF_16, StandardCharsets.UTF_16BE, StandardCharsets.UTF_16LE };
            for (Charset charset : charsets) {
                value.put(lowerAscii(charset.name()), charset);
                for (String alias : charset.aliases) {
                    value.put(lowerAscii(alias), charset);
                }
            }
        }
    }

    // brolgac: the UTF-32 charsets by name and alias in lower case. Only a lookup by name and
    // availableCharsets come here. So the three charsets are created, and their coders linked,
    // only in a program that reaches one of those or reads one of StandardCharsets' constants
    // for them.
    static class Utf32Names {
        private static final Map<String, Charset> value = new HashMap<>();

        static {
            Charset[] charsets = { Utf32Charsets.UTF_32, Utf32Charsets.UTF_32BE, Utf32Charsets.UTF_32LE };
            for (Charset charset : charsets) {
                value.put(lowerAscii(charset.name()), charset);
                for (String alias : charset.aliases) {
                    value.put(lowerAscii(alias), charset);
                }
            }
        }
    }
}
