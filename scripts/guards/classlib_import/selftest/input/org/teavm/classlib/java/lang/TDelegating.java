/*
 *  Copyright 2026 Selftest.
 *
 *  Licensed under the Apache License, Version 2.0 (the "License");
 *  you may not use this file except in compliance with the License.
 */
package org.teavm.classlib.java.lang;

import org.teavm.interop.DelegateTo;

public class TDelegating {
    @DelegateTo
    public native void run();
}
