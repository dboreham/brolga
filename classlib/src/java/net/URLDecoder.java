/*
 *  Copyright 2019 Alexey Andreev.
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
 *  Changed by the brolgac project: renamed from TeaVM's TURLDecoder to java.net.URLDecoder,
 *  and possibly edited since. classlib/imported.toml records the upstream file and commit.
 */

package java.net;

import java.io.UnsupportedEncodingException;
import java.nio.ByteBuffer;
import java.nio.CharBuffer;
import java.nio.charset.Charset;
import java.nio.charset.IllegalCharsetNameException;
import java.nio.charset.UnsupportedCharsetException;
import java.util.Objects;

public final class URLDecoder {
    private URLDecoder() {
    }

    @Deprecated
    public static String decode(String s) {
        return decode(s, Charset.defaultCharset());
    }

    public static String decode(String s, String enc) throws UnsupportedEncodingException {
        Objects.requireNonNull(enc);
        if (enc.isEmpty()) {
            throw new UnsupportedEncodingException("URLDecoder: empty string enc parameter");
        }
        // The name is looked at first, whether or not the string has escapes (fixture UrlCoding).
        Charset charset;
        try {
            charset = Charset.forName(enc);
        } catch (IllegalCharsetNameException | UnsupportedCharsetException e) {
            throw new UnsupportedEncodingException(enc);
        }
        return decode(s, charset);
    }

    public static String decode(String s, Charset charset) {
        Objects.requireNonNull(charset, "Charset");
        char[] strBuf = new char[s.length()];
        byte[] buf = new byte[s.length() / 3];
        int bufLen = 0;

        for (int i = 0; i < s.length();) {
            char c = s.charAt(i);
            if (c == '+') {
                strBuf[bufLen] = ' ';
            } else if (c == '%') {
                int len = 0;
                do {
                    if (i + 2 >= s.length()) {
                        throw new IllegalArgumentException(
                                "URLDecoder: Incomplete trailing escape (%) pattern");
                    }
                    int d1 = hexDigit(s.charAt(i + 1));
                    int d2 = hexDigit(s.charAt(i + 2));
                    buf[len++] = (byte) ((d1 << 4) + d2);
                    i += 3;
                } while (i < s.length() && s.charAt(i) == '%');

                CharBuffer cb = charset.decode(ByteBuffer.wrap(buf, 0, len));
                len = cb.length();
                System.arraycopy(cb.array(), 0, strBuf, bufLen, len);
                bufLen += len;
                continue;
            } else {
                strBuf[bufLen] = c;
            }
            i++;
            bufLen++;
        }
        return new String(strBuf, 0, bufLen);
    }

    /** The value of an ASCII hex digit: no sign and no digit of another script is one. */
    private static int hexDigit(char c) {
        if (c >= '0' && c <= '9') {
            return c - '0';
        }
        if (c >= 'a' && c <= 'f' || c >= 'A' && c <= 'F') {
            return (c | 0x20) - 'a' + 10;
        }
        throw new IllegalArgumentException("URLDecoder: Illegal hex characters in escape (%) "
                + "pattern - not a hexadecimal digit: \"" + c + "\" = " + (int) c);
    }
}
