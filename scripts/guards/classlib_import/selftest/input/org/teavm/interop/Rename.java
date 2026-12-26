package org.teavm.interop;

import java.lang.annotation.*;

@Retention(RetentionPolicy.CLASS)
public @interface Rename {
    String value();
}
