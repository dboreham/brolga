/*
 *  Copyright 2026 Selftest.
 *
 *  Licensed under the Apache License, Version 2.0 (the "License");
 *  you may not use this file except in compliance with the License.
 */
package org.teavm.classlib.java.util;

import java.util.function.Supplier;
import org.teavm.classlib.java.lang.*;
import org.teavm.interop.Superclass;

@Superclass("java.lang.Object")
public class TGadget extends TWidget {
    public TGadget(String name) {
        Supplier<TWidget> s = TWidget::new;
    }
}
