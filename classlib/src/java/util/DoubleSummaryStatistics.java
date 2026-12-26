/*
 *  Copyright 2023 ihromant.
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
 *  Changed by the brolgac project: renamed from TeaVM's TDoubleSummaryStatistics to java.util.DoubleSummaryStatistics,
 *  and possibly edited since. classlib/imported.toml records the upstream file and commit.
 */
package java.util;

import java.util.function.DoubleConsumer;

/**
 * Sums with Kahan's compensation, as JVM probes show: each addition first subtracts the previous
 * addition's rounding overshoot, and the running sum is the result. When that sum is NaN, the
 * plain left-to-right sum is the result instead, so a sum that reaches an infinity reports it.
 */
public class DoubleSummaryStatistics implements DoubleConsumer {
    private long count;
    private double sum;
    private double overshoot;
    private double plainSum;
    private double min = Double.POSITIVE_INFINITY;
    private double max = Double.NEGATIVE_INFINITY;

    public DoubleSummaryStatistics() { }

    public DoubleSummaryStatistics(long count, double min, double max, double sum)
            throws IllegalArgumentException {
        if (count < 0L) {
            throw new IllegalArgumentException("Negative count value");
        }
        if (count > 0L && min > max) {
            throw new IllegalArgumentException("Minimum greater than maximum");
        }
        if (count == 0L) {
            return;
        }
        boolean minNan = Double.isNaN(min);
        boolean maxNan = Double.isNaN(max);
        boolean sumNan = Double.isNaN(sum);
        if ((!minNan || !maxNan || !sumNan) && (minNan || maxNan || sumNan)) {
            throw new IllegalArgumentException("Some, not all, of the minimum, maximum, or sum is NaN");
        }

        this.count = count;
        this.sum = sum;
        this.plainSum = sum;
        this.min = min;
        this.max = max;
    }

    @Override
    public void accept(double value) {
        ++count;
        add(value);
        plainSum += value;
        min = Math.min(min, value);
        max = Math.max(max, value);
    }

    public void combine(DoubleSummaryStatistics that) {
        this.count = this.count + that.count;
        add(that.sum);
        add(-that.overshoot);
        plainSum += that.plainSum;

        this.min = Math.min(this.min, that.min);
        this.max = Math.max(this.max, that.max);
    }

    private void add(double value) {
        double corrected = value - overshoot;
        double next = sum + corrected;
        overshoot = (next - sum) - corrected;
        sum = next;
    }

    public final long getCount() {
        return count;
    }

    public final double getSum() {
        return Double.isNaN(sum) ? plainSum : sum;
    }

    public final double getMin() {
        return min;
    }

    public final double getMax() {
        return max;
    }

    public final double getAverage() {
        return count > 0 ? getSum() / count : 0.0d;
    }

    @Override
    public String toString() {
        StringBuilder text = new StringBuilder(getClass().getSimpleName());
        // The formatter writes the default locale's digits and decimal separator.
        new Formatter(text).format("{count=%d, sum=%f, min=%f, average=%f, max=%f}",
                count, getSum(), min, getAverage(), max);
        return text.toString();
    }
}
