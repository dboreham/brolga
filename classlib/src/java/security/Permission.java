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
 *  Changed by the brolgac project: renamed from TeaVM's TPermission to java.security.Permission,
 *  and possibly edited since. classlib/imported.toml records the upstream file and commit.
 */
package java.security;

import java.io.Serializable;

public abstract class Permission implements Guard, Serializable {
    private String name;

    public Permission(String name) {
        this.name = name;
    }

    // The message is the JVM's (fixture SecurityPermissions).
    @Override
    public void checkGuard(Object object) throws SecurityException {
        throw new SecurityException("checking permissions is not supported");
    }

    public abstract boolean implies(Permission permission);

    @Override
    public abstract boolean equals(Object obj);

    @Override
    public abstract int hashCode();

    public final String getName() {
        return name;
    }

    public abstract String getActions();

    public PermissionCollection newPermissionCollection() {
        return null;
    }

    @Override
    public String toString() {
        String actions = getActions();
        String head = "(\"" + getClass().getName() + "\" \"" + name;
        return actions == null || actions.isEmpty() ? head + "\")" : head + "\" \"" + actions + "\")";
    }
}
