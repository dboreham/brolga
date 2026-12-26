/*
 *  Copyright 2026 Selftest.
 *
 *  Licensed under the Apache License, Version 2.0 (the "License");
 *  you may not use this file except in compliance with the License.
 */
/*
 *  Changed by the brolgac project: renamed from TeaVM's TGear to java.util.Gear,
 *  and possibly edited since. classlib/imported.toml records the upstream file and commit.
 */
package java.util;

public enum Gear {
    LOW(Cog.class),
    HIGH(Cog.class) {
        @Override
        Cog cog() {
            return new Cog();
        }
    };

    Gear(Class<?> type) {
    }

    Cog cog() {
        return null;
    }
}
