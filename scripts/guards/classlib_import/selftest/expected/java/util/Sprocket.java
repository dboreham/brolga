/*
 *  Copyright 2026 Selftest.
 *
 *  Licensed under the Apache License, Version 2.0 (the "License");
 *  you may not use this file except in compliance with the License.
 */
/*
 *  Changed by the brolgac project: renamed from TeaVM's TSprocket to java.util.Sprocket,
 *  and possibly edited since. classlib/imported.toml records the upstream file and commit.
 */
package java.util;

import java.util.function.Function;

public class Sprocket extends java.lang.Gizmo {
    public Comparable<Widget> anonymous() {
        return new Comparable<Widget>() {
            @Override
            public int compareTo(Widget other) {
                return 0;
            }
        };
    }

    public Widget inferred() {
        var widget = new Widget(1);
        Function<Widget, Widget> same = w -> w;
        return same.apply(widget);
    }

    public boolean equals(Object other) {
        return other == this;
    }

    static class Gizmo {
    }
}
