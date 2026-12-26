/*
 *  Copyright 2026 Selftest.
 *
 *  Licensed under the Apache License, Version 2.0 (the "License");
 *  you may not use this file except in compliance with the License.
 */
/*
 *  Changed by the brolgac project: renamed from TeaVM's TGadget to java.util.Gadget,
 *  and possibly edited since. classlib/imported.toml records the upstream file and commit.
 */
package java.util;

import java.util.function.Supplier;

public class Gadget extends Object {
    public Gadget(String name) {
        Supplier<Widget> s = Widget::new;
    }
}
