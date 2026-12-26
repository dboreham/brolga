/*
 *  Copyright 2026 Selftest.
 *
 *  Licensed under the Apache License, Version 2.0 (the "License");
 *  you may not use this file except in compliance with the License.
 */
package org.teavm.classlib.java.lang;

import org.teavm.classlib.java.lang.TGizmo;
import org.teavm.classlib.java.util.TGadget;
import org.teavm.interop.Import;
import org.teavm.interop.NoSideEffects;
import org.teavm.interop.Remove;
import org.teavm.interop.Rename;

/** A TWidget holds a TGadget; "TWidget" in this comment stays. */
@NoSideEffects
public class TWidget extends TGizmo implements Comparable<TWidget> {
    public static final String NAME = "TWidget";
    private final int TWidgetCount;

    public TWidget(int count) {
        TWidgetCount = count;
    }

    public TWidget() {
        this(0);
    }

    @Import(name = "widget_size")
    @NoSideEffects
    public static native int size(TWidget w, TWidget[] all, java.lang.String s);

    @Rename("clone")
    public Object clone0() {
        return new TWidget(TWidgetCount);
    }

    /**
     * Gone after import.
     */
    @Remove
    public void removed() {
    }

    public org.teavm.classlib.java.util.TGadget gadget(TWidget.Inner inner) {
        return new TGadget(inner.toString());
    }

    @Override
    public int compareTo(TWidget other) {
        return Integer.compare(TWidgetCount, other.TWidgetCount);
    }

    public static class Inner {
        TWidget owner;
    }
}
