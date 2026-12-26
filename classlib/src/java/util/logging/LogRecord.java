/*
 *  Copyright 2014 Alexey Andreev.
 *
 *  Licensed under the Apache License, Version 2.0 (the "License");
 *  you may not use this file except in compliance with the License.
 *  You may obtain a copy of the License at
 *
 *       http://www.apache.org/licenses/LICENSE-2.0
 *
 *  Unless required by applicable law or agreed to in writing, software
 *  distributed under the License is distributed on an "AS IS" BASIS,
 *  WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 *  See the License for the specific language governing permissions and
 *  limitations under the License.
 */
/*
 *  Changed by the brolgac project: renamed from TeaVM's TLogRecord to java.util.logging.LogRecord,
 *  and possibly edited since. classlib/imported.toml records the upstream file and commit.
 */
package java.util.logging;

import java.io.Serializable;
import java.time.Instant;
import java.util.Objects;
import java.util.ResourceBundle;
import brolga.internal.PlatformLogger;

// brolgac: the time is kept as seconds and nanoseconds, and an Instant is made only when
// getInstant asks, so a program that only logs links no java.time. SimpleFormatter reads the time
// through __jrtEpochSecond and __jrtNano; the compiler sends those calls to the getInstant forms
// when a class overrides getInstant.
public class LogRecord extends Object implements Serializable {
    private static long sequenceNumberGenerator;
    private Level level;
    private String loggerName;
    private String message;
    private long epochSecond;
    private int nano;
    /** The instant setInstant was given or getInstant made for the time above, or null. */
    private Instant instant;
    /** The nanoseconds of what an overriding getInstant last answered. */
    private transient int askedNano;
    private Object[] parameters;
    private long sequenceNumber;
    private String sourceClassName;
    private String sourceMethodName;
    /** Whether the source is known: inferred at its first read, or set. */
    private transient boolean sourceSettled;
    private Throwable thrown;
    private ResourceBundle resourceBundle;
    private String resourceBundleName;

    public LogRecord(Level level, String msg) {
        this.level = Objects.requireNonNull(level);
        this.message = msg;
        setTime(System.currentTimeMillis());
        this.sequenceNumber = sequenceNumberGenerator++;
    }

    public Level getLevel() {
        return level;
    }

    public void setLevel(Level level) {
        this.level = Objects.requireNonNull(level);
    }

    public String getLoggerName() {
        return loggerName;
    }

    public void setLoggerName(String loggerName) {
        this.loggerName = loggerName;
    }

    public String getMessage() {
        return message;
    }

    public void setMessage(String message) {
        this.message = message;
    }

    @Deprecated
    public long getMillis() {
        if (epochSecond < 0 && nano > 0) {
            // The whole seconds round down, so near Long.MIN_VALUE only the sum is in range.
            return Math.addExact(Math.multiplyExact(epochSecond + 1, 1000L), nano / 1_000_000 - 1000);
        }
        return Math.addExact(Math.multiplyExact(epochSecond, 1000L), nano / 1_000_000);
    }

    @Deprecated
    public void setMillis(long millis) {
        setTime(millis);
    }

    private void setTime(long millis) {
        epochSecond = Math.floorDiv(millis, 1000L);
        nano = Math.floorMod(millis, 1000) * 1_000_000;
        instant = null;
    }

    public Instant getInstant() {
        if (instant == null) {
            instant = Instant.ofEpochSecond(epochSecond, nano);
        }
        return instant;
    }

    /** Throws {@code ArithmeticException} for an instant whose milliseconds overflow a long. */
    public void setInstant(Instant instant) {
        Objects.requireNonNull(instant).toEpochMilli();
        this.instant = instant;
        epochSecond = instant.getEpochSecond();
        nano = instant.getNano();
    }

    /** The seconds of the record's time since the epoch, without making an Instant. */
    long __jrtEpochSecond() {
        return epochSecond;
    }

    /** The nanoseconds of the record's time within its second. */
    int __jrtNano() {
        return nano;
    }

    /**
     * {@link #__jrtEpochSecond} when a class overrides getInstant, which then decides. It is asked
     * once, here, for the nanoseconds too.
     */
    long __jrtInstantEpochSecond() {
        Instant asked = getInstant();
        askedNano = asked.getNano();
        return asked.getEpochSecond();
    }

    /** {@link #__jrtNano} when a class overrides getInstant. Call __jrtEpochSecond first. */
    int __jrtInstantNano() {
        return askedNano;
    }

    public Object[] getParameters() {
        return parameters;
    }

    public void setParameters(Object[] parameters) {
        this.parameters = parameters;
    }

    public long getSequenceNumber() {
        return sequenceNumber;
    }

    public void setSequenceNumber(long sequenceNumber) {
        this.sequenceNumber = sequenceNumber;
    }

    public String getSourceClassName() {
        if (!sourceSettled) {
            inferCaller();
        }
        return sourceClassName;
    }

    public void setSourceClassName(String sourceClassName) {
        sourceSettled = true;
        this.sourceClassName = sourceClassName;
    }

    public String getSourceMethodName() {
        if (!sourceSettled) {
            inferCaller();
        }
        return sourceMethodName;
    }

    public void setSourceMethodName(String sourceMethodName) {
        sourceSettled = true;
        this.sourceMethodName = sourceMethodName;
    }

    /**
     * Infers the source, once, from the stack at the first read: the frame that called into the
     * logging call in progress. That is the first frame after the innermost {@code Logger} frame
     * that is neither a {@code Logger} frame nor a frame of a class that implements
     * {@code System.Logger}. Probes of the JDK: a call through a {@code Logger} subclass that
     * overrides {@code log(LogRecord)} names the override; a call through {@code System.Logger}
     * names the program's caller; a call from a program's own {@code System.Logger} class, or its
     * subclass, skips those frames too; a record read when no {@code Logger} call is in progress,
     * or kept and read after the call returned, has no source.
     */
    private void inferCaller() {
        sourceSettled = true;
        long frame = PlatformLogger.sourceFrame();
        if (frame >= 0) {
            sourceClassName = PlatformLogger.frameClass(frame);
            sourceMethodName = PlatformLogger.frameMethod(frame);
        }
    }

    public Throwable getThrown() {
        return thrown;
    }

    public void setThrown(Throwable thrown) {
        this.thrown = thrown;
    }

    public ResourceBundle getResourceBundle() {
        return resourceBundle;
    }

    public void setResourceBundle(ResourceBundle bundle) {
        this.resourceBundle = bundle;
    }

    public String getResourceBundleName() {
        return resourceBundleName;
    }

    public void setResourceBundleName(String name) {
        this.resourceBundleName = name;
    }
}
