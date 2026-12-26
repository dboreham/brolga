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
 *  Changed by the brolgac project: renamed from TeaVM's TFormatter to java.util.logging.Formatter,
 *  and possibly edited since. classlib/imported.toml records the upstream file and commit.
 */
package java.util.logging;

import java.text.MessageFormat;
import java.util.MissingResourceException;
import java.util.ResourceBundle;
import java.util.logging.LogRecord;

public abstract class Formatter {
    protected Formatter() {
    }

    public abstract String format(LogRecord record);

    public String getHead(Handler h) {
        return "";
    }

    public String getTail(Handler h) {
        return "";
    }

    /**
     * The record's message, first replaced by its entry in the record's bundle when it has one
     * and the bundle has the key, then with its parameters substituted by {@link MessageFormat}
     * when it has parameters and a brace followed by a digit; unchanged otherwise, or when it is
     * not a valid pattern. A parameter that needs locale data the library lacks throws, so the
     * parameter is never dropped without a report, and so does a date or time element.
     *
     * <p>Probe FormatMessageCalls: the record's message, its bundle, the bundle's entry and the
     * record's parameters are asked for in this order, once each, and no monitor is held.
     */
    public String formatMessage(LogRecord record) {
        String text = record.getMessage();
        ResourceBundle bundle = record.getResourceBundle();
        if (bundle != null) {
            // By the probe a missing entry is the only failure of a lookup that is passed over: a
            // value that is no string, and anything else the bundle throws, reach the caller.
            try {
                text = bundle.getString(text);
            } catch (MissingResourceException absent) {
                // The key is then the format string, as documented.
            }
        }
        // By the probe an Exception from getParameters, of any class, leaves the text as it is,
        // and a Throwable that is no Exception reaches the caller.
        Object[] parameters;
        try {
            parameters = record.getParameters();
        } catch (Exception failure) {
            return text;
        }
        // The documented rules; a record without a message has no text to look for a reference in.
        if (parameters == null || parameters.length == 0 || text == null || !hasArgumentReference(text)) {
            return text;
        }
        try {
            return MessageFormat.__jrtFormatLogMessage(text, parameters);
        } catch (UnsupportedOperationException refusal) {
            // The library's own refusal. MessageFormat reports an argument's as another class.
            throw refusal;
        } catch (Exception failure) {
            // By the probe, a pattern or an argument that fails leaves the text as it is.
            return text;
        }
    }

    private static boolean hasArgumentReference(String format) {
        for (int i = format.indexOf('{'); i >= 0 && i + 1 < format.length(); i = format.indexOf('{', i + 1)) {
            char next = format.charAt(i + 1);
            if (next >= '0' && next <= '9') {
                return true;
            }
        }
        return false;
    }
}
