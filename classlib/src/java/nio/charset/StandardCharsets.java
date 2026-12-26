/*
 *  Copyright 2018 Alexey Andreev.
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
 *  Changed by the brolgac project: renamed from TeaVM's TStandardCharsets to java.nio.charset.StandardCharsets,
 *  and possibly edited since. classlib/imported.toml records the upstream file and commit.
 */
package java.nio.charset;

import brolga.internal.SingleByteCharset;

// brolgac: the UTF-16 and UTF-32 constants are inherited from Utf16Charsets and Utf32Charsets,
// each initialized only when one of its constants is read.
public final class StandardCharsets implements Utf16Charsets, Utf32Charsets {
    private StandardCharsets() {
    }

    // brolgac: the codecs are this library's own.
    public static final Charset UTF_8 = new Utf8Charset();
    public static final Charset US_ASCII = SingleByteCharset.ascii();
    public static final Charset ISO_8859_1 = SingleByteCharset.latin1();
}
