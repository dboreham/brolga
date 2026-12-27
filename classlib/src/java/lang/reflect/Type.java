/*
 *  Copyright 2020 by Joerg Hohwiller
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
 *  Changed by the brolgac project: renamed from TeaVM's TType to java.lang.reflect.Type,
 *  and possibly edited since. classlib/imported.toml records the upstream file and commit.
 */
package java.lang.reflect;

public interface Type {
    default String getTypeName() {
        // A Class object inherits this method, so it answers for itself (fixture ReflectTypes).
        Object self = this;
        return self instanceof Class<?> cls ? cls.getTypeName() : toString();
    }
}
