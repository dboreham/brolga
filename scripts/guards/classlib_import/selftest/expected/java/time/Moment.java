/*
 *  Copyright 2026 Selftest.
 *
 *  Licensed under the Apache License, Version 2.0 (the "License");
 *  you may not use this file except in compliance with the License.
 */
/*
 *  Changed by the brolgac project: renamed from TeaVM's org.threeten.bp.Moment to java.time.Moment,
 *  and possibly edited since. classlib/imported.toml records the upstream file and commit.
 */
/*
 * Copyright (c) 2007-present, Selftest Authors
 *
 * All rights reserved.
 *
 * Redistribution and use in source and binary forms, with or without
 * modification, are permitted provided that the following conditions are met:
 *
 *  * Redistributions of source code must retain the above copyright notice,
 *    this list of conditions and the following disclaimer.
 *
 *  * Redistributions in binary form must reproduce the above copyright notice,
 *    this list of conditions and the following disclaimer in the documentation
 *    and/or other materials provided with the distribution.
 *
 *  * Neither the name of Selftest nor the names of its contributors
 *    may be used to endorse or promote products derived from this software
 *    without specific prior written permission.
 *
 * THIS SOFTWARE IS PROVIDED BY THE COPYRIGHT HOLDERS AND CONTRIBUTORS
 * "AS IS" AND ANY EXPRESS OR IMPLIED WARRANTIES ARE DISCLAIMED.
 */
package java.time;

import java.time.temporal.Unit;

/**
 * ThreeTen classes keep their names: only the package changes.
 */
public final class Moment implements Comparable<Moment> {
    private final Unit unit;

    public Moment(Unit unit) {
        this.unit = unit;
    }

    public static Moment of(java.time.temporal.Unit unit) {
        return new Moment(unit);
    }

    @Override
    public int compareTo(Moment other) {
        return unit.ordinal() - other.unit.ordinal();
    }
}
