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
 *  Changed by the brolgac project: renamed from TeaVM's TMatchResult to java.util.regex.MatchResult,
 *  and possibly edited since. classlib/imported.toml records the upstream file and commit.
 */

/*
 *  Licensed to the Apache Software Foundation (ASF) under one or more
 *  contributor license agreements.  See the NOTICE file distributed with
 *  this work for additional information regarding copyright ownership.
 *  The ASF licenses this file to You under the Apache License, Version 2.0
 *  (the "License"); you may not use this file except in compliance with
 *  the License.  You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 *  Unless required by applicable law or agreed to in writing, software
 *  distributed under the License is distributed on an "AS IS" BASIS,
 *  WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 *  See the License for the specific language governing permissions and
 *  limitations under the License.
 */

/*
 * @author Nikolay A. Kuznetsov
 */
package java.util.regex;

import java.util.Map;
import java.util.Objects;

/**
 * Holds the results of a successful match of a {@link TPattern} against a
 * given string. The result is divided into groups, with one group for each
 * pair of parentheses in the regular expression and an additional group for
 * the whole regular expression. The start, end, and contents of each group
 * can be queried.
 *
 * @see TMatcher
 * @see TMatcher#toMatchResult()
 *
 * @author Nikolay A. Kuznetsov
 */
public interface MatchResult {

    int end();

    int end(int group);

    default int end(String name) {
        return end(groupIndex(this, name));
    }

    String group();

    String group(int group);

    default String group(String name) {
        return group(groupIndex(this, name));
    }

    int groupCount();

    int start();

    int start(int group);

    default int start(String name) {
        return start(groupIndex(this, name));
    }

    default Map<String, Integer> namedGroups() {
        throw new UnsupportedOperationException("namedGroups()");
    }

    default boolean hasMatch() {
        throw new UnsupportedOperationException("hasMatch()");
    }

    // brolgac: the group number for a name, with the message Matcher uses. A null name is refused
    // before namedGroups() is asked (fixture MatchResultNames).
    private static int groupIndex(MatchResult result, String name) {
        Objects.requireNonNull(name, "Group name");
        Integer index = result.namedGroups().get(name);
        if (index == null) {
            throw new IllegalArgumentException("No group with name <" + name + ">");
        }
        return index;
    }
}
