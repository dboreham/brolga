/*
 *  Copyright 2026 Selftest.
 *
 *  Licensed under the Apache License, Version 2.0 (the "License");
 *  you may not use this file except in compliance with the License.
 */
/*
 *  Changed by the brolgac project: renamed from TeaVM's TWidget to java.lang.Widget,
 *  and possibly edited since. classlib/imported.toml records the upstream file and commit.
 */
package java.lang;

import java.util.Gadget;

/** A TWidget holds a TGadget; "TWidget" in this comment stays. */
public class Widget extends Gizmo implements Comparable<Widget> {
    public static final String NAME = "TWidget";
    private final int TWidgetCount;

    public Widget(int count) {
        TWidgetCount = count;
    }

    public Widget() {
        this(0);
    }

    public static native int size(Widget w, Widget[] all, java.lang.String s);

    public Object clone() {
        return new Widget(TWidgetCount);
    }

    public java.util.Gadget gadget(Widget.Inner inner) {
        return new Gadget(inner.toString());
    }

    @Override
    public int compareTo(Widget other) {
        return Integer.compare(TWidgetCount, other.TWidgetCount);
    }

    public static class Inner {
        Widget owner;
    }
}
