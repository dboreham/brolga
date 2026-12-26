/*
 *  Copyright 2026 Selftest.
 *
 *  Licensed under the Apache License, Version 2.0 (the "License");
 *  you may not use this file except in compliance with the License.
 */
package org.teavm.classlib.java.util;

import java.util.function.Function;
import org.teavm.classlib.java.lang.TGizmo;
import org.teavm.classlib.java.lang.TWidget;
import org.teavm.interop.Rename;

public class TSprocket extends TGizmo {
    public Comparable<TWidget> anonymous() {
        return new Comparable<TWidget>() {
            @Override
            public int compareTo(TWidget other) {
                return 0;
            }
        };
    }

    public TWidget inferred() {
        var widget = new TWidget(1);
        Function<TWidget, TWidget> same = w -> w;
        return same.apply(widget);
    }

    public boolean equals(Object other) {
        return false;
    }

    @Rename("equals")
    public boolean equals0(Object other) {
        return other == this;
    }

    static class Gizmo {
    }
}
