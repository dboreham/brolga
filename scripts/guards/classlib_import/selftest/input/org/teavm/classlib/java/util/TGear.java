/*
 *  Copyright 2026 Selftest.
 *
 *  Licensed under the Apache License, Version 2.0 (the "License");
 *  you may not use this file except in compliance with the License.
 */
package org.teavm.classlib.java.util;

public enum TGear {
    LOW(TCog.class),
    HIGH(TCog.class) {
        @Override
        TCog cog() {
            return new TCog();
        }
    };

    TGear(Class<?> type) {
    }

    TCog cog() {
        return null;
    }
}
