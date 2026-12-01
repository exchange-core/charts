/*
 * Copyright 2026 Maksim Zheravin
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package exchange.core2.charts;

import org.HdrHistogram.Histogram;
import org.HdrHistogram.HistogramIterationValue;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Evaluates a smooth, area-preserving adaptive kernel density estimate (KDE) directly from an
 * {@link Histogram}'s occupied buckets. Uses a per-series quantization floor to suppress discrete
 * timer-tick aliasing while preserving real modes and widening bandwidth only in sparse tails.
 */
final class KernelDensity {
    private static final double SQRT_2_PI = Math.sqrt(2.0 * Math.PI);
    private static final double KERNEL_CUTOFF_SIGMAS = 4.5;
    private static final double TAIL_RATIO_THRESHOLD = 0.05;
    private static final double MAX_TAIL_MULTIPLIER = 3.5;

    private KernelDensity() { }

    record Curve(double[] grid, double[] density) { }

    static Curve evaluate(LatencySeries series, double minPs, double maxPs,
                          int points, DistributionScale scale) {
        boolean log = scale == DistributionScale.LOGARITHMIC;
        double uMin = toCoord(minPs, log);
        double uMax = toCoord(maxPs, log);
        double span = uMax - uMin;
        if (points < 2 || span <= 0) {
            throw new IllegalArgumentException("Invalid KDE grid bounds");
        }

        Histogram histogram = series.histogram();
        LatencyUnit unit = series.unit();
        long totalCount = histogram.getTotalCount();

        List<double[]> buckets = new ArrayList<>();
        for (HistogramIterationValue point : histogram.recordedValues()) {
            long count = point.getCountAtValueIteratedTo();
            if (count <= 0) continue;
            double valuePs = unit.toPicoseconds(point.getValueIteratedTo());
            if (valuePs <= 0) continue;
            buckets.add(new double[] { toCoord(valuePs, log), (double) count / totalCount });
        }

        double h0 = baseBandwidth(series, buckets, uMin, uMax, log);

        double[] grid = new double[points];
        for (int i = 0; i < points; i++) {
            grid[i] = uMin + span * i / (points - 1);
        }

        double[] pilot = new double[buckets.size()];
        double pilotPeak = evaluatePilotAtBuckets(buckets, h0, pilot);

        double[] density = new double[points];
        double step = span / (points - 1);
        for (int b = 0; b < buckets.size(); b++) {
            double u = buckets.get(b)[0];
            double weight = buckets.get(b)[1];
            double h = adaptiveBandwidth(h0, pilot[b], pilotPeak);
            double radius = KERNEL_CUTOFF_SIGMAS * h;
            int iStart = Math.max(0, (int) Math.floor((u - radius - uMin) / step));
            int iEnd = Math.min(points - 1, (int) Math.ceil((u + radius - uMin) / step));
            double invH = 1.0 / h;
            double norm = weight * invH / SQRT_2_PI;
            for (int i = iStart; i <= iEnd; i++) {
                double z = (grid[i] - u) * invH;
                density[i] += norm * Math.exp(-0.5 * z * z);
            }
        }
        return new Curve(grid, density);
    }

    private static double baseBandwidth(LatencySeries series, List<double[]> buckets,
                                        double uMin, double uMax, boolean log) {
        Histogram h = series.histogram();
        LatencyUnit unit = series.unit();
        double q25 = toCoord(unit.toPicoseconds(h.getValueAtPercentile(25)), log);
        double q75 = toCoord(unit.toPicoseconds(h.getValueAtPercentile(75)), log);
        double iqr = Math.max(0, q75 - q25);

        double mean = 0;
        for (double[] b : buckets) mean += b[0] * b[1];
        double var = 0;
        for (double[] b : buckets) {
            double d = b[0] - mean;
            var += b[1] * d * d;
        }
        double std = Math.sqrt(Math.max(0, var));
        double robustSigma = iqr > 0 ? Math.min(std, iqr / 1.349) : std;
        if (robustSigma <= 0) {
            robustSigma = (uMax - uMin) * 0.02;
        }

        // Effective resolution-aware floor prevents jagged comb artifacts when timer ticks
        // or HDR bucket boundaries are discrete relative to the rendered grid.
        double silverman = 0.9 * robustSigma * Math.pow(Math.max(1, h.getTotalCount()), -0.2);
        double iqrFloor = iqr > 0 ? 0.14 * iqr : (uMax - uMin) * 0.015;
        double stepFloor = bodyQuantizationStep(series, log) * 1.25;
        double spanFloor = (uMax - uMin) * 0.004;
        return Math.max(Math.max(silverman, iqrFloor), Math.max(stepFloor, spanFloor));
    }

    private static double bodyQuantizationStep(LatencySeries series, boolean log) {
        Histogram histogram = series.histogram();
        LatencyUnit unit = series.unit();
        double low = unit.toPicoseconds(histogram.getValueAtPercentile(1));
        double high = unit.toPicoseconds(histogram.getValueAtPercentile(90));
        List<Double> gaps = new ArrayList<>();
        double prev = Double.NaN;
        for (HistogramIterationValue point : histogram.recordedValues()) {
            double ps = unit.toPicoseconds(point.getValueIteratedTo());
            if (ps < low || ps > high) continue;
            double u = toCoord(ps, log);
            if (!Double.isNaN(prev)) {
                double gap = u - prev;
                if (gap > 0) gaps.add(gap);
            }
            prev = u;
        }
        if (gaps.size() < 16) return 0;
        Collections.sort(gaps);
        return gaps.get(gaps.size() / 2);
    }

    private static double evaluatePilotAtBuckets(List<double[]> buckets, double h0, double[] pilot) {
        double peak = 0;
        double invH = 1.0 / h0;
        double cutoff = KERNEL_CUTOFF_SIGMAS * h0;
        int n = buckets.size();
        for (int i = 0; i < n; i++) {
            double ui = buckets.get(i)[0];
            double sum = 0;
            for (int j = i; j >= 0; j--) {
                double d = ui - buckets.get(j)[0];
                if (d > cutoff) break;
                double z = d * invH;
                sum += buckets.get(j)[1] * Math.exp(-0.5 * z * z);
            }
            for (int j = i + 1; j < n; j++) {
                double d = buckets.get(j)[0] - ui;
                if (d > cutoff) break;
                double z = d * invH;
                sum += buckets.get(j)[1] * Math.exp(-0.5 * z * z);
            }
            double val = sum * invH / SQRT_2_PI;
            pilot[i] = val;
            if (val > peak) peak = val;
        }
        return peak;
    }

    private static double adaptiveBandwidth(double h0, double pilotDensity, double pilotPeak) {
        if (pilotPeak <= 0 || pilotDensity <= 0) return h0 * MAX_TAIL_MULTIPLIER;
        double threshold = TAIL_RATIO_THRESHOLD * pilotPeak;
        if (pilotDensity >= threshold) return h0;
        double factor = Math.sqrt(threshold / pilotDensity);
        return h0 * Math.min(MAX_TAIL_MULTIPLIER, Math.max(1.0, factor));
    }

    private static double toCoord(double ps, boolean log) {
        return log ? Math.log10(ps) : ps;
    }
}
