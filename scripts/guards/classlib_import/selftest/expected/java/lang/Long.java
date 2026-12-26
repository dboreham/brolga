/*
 *  Copyright 2026 Selftest.
 *
 *  Licensed under the Apache License, Version 2.0 (the "License");
 *  you may not use this file except in compliance with the License.
 */
/*
 *  Changed by the brolgac project: renamed from TeaVM's TLong to java.lang.Long,
 *  and possibly edited since. classlib/imported.toml records the upstream file and commit.
 */
package java.lang;

public final class Long {
    public static native int compare(long a, long b);
}
