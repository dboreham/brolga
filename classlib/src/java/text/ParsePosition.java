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
 *  Changed by the brolgac project: renamed from TeaVM's TParsePosition to java.text.ParsePosition,
 *  and possibly edited since. classlib/imported.toml records the upstream file and commit.
 */
package java.text;

public class ParsePosition {
    // brolgac: MessageFormat.parse and ChoiceFormat.parse use these directly.
    int currentPosition;
    int errorIndex = -1;

    public ParsePosition(int index) {
        currentPosition = index;
    }

    @Override
    public boolean equals(Object object) {
        if (!(object instanceof ParsePosition)) {
            return false;
        }
        ParsePosition pos = (ParsePosition) object;
        return currentPosition == pos.currentPosition && errorIndex == pos.errorIndex;
    }

    public int getErrorIndex() {
        return errorIndex;
    }

    public int getIndex() {
        return currentPosition;
    }

    @Override
    public int hashCode() {
        // brolgac: the JDK's value, found by probes.
        return (errorIndex << 16) | currentPosition;
    }

    public void setErrorIndex(int index) {
        errorIndex = index;
    }

    public void setIndex(int index) {
        currentPosition = index;
    }

    @Override
    public String toString() {
        // brolgac: the JDK's layout.
        return getClass().getName() + "[index=" + currentPosition + ",errorIndex=" + errorIndex + "]";
    }
}
