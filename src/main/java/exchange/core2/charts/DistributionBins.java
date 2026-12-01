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

import org.HdrHistogram.HistogramIterationValue;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** Counts samples against common boundaries after normalizing recording units. */
final class DistributionBins {
    private DistributionBins() { }

    /** Uses shared bins wide enough to aggregate discrete timing steps in the dense body. */
    static int binCount(List<LatencySeries> series, double min, double max,
                        DistributionScale scale, int limit) {
        double span = scale == DistributionScale.LOGARITHMIC ? Math.log(max / min) : max - min;
        double minimumWidth = 0;
        for (LatencySeries item : series) {
            double low = item.unit().toPicoseconds(item.histogram().getValueAtPercentile(1));
            double high = item.unit().toPicoseconds(item.histogram().getValueAtPercentile(90));
            List<Double> gaps = new ArrayList<>();
            double previous = 0;
            for (HistogramIterationValue point : item.histogram().recordedValues()) {
                double value = item.unit().toPicoseconds(point.getValueIteratedTo());
                if (value < low || value > high) continue;
                if (previous > 0) gaps.add(value - previous);
                previous = value;
            }
            // Too few occupied values do not establish a timing step: retain real isolated peaks.
            if (gaps.size() >= 24) {
                Collections.sort(gaps);
                double step = gaps.get(gaps.size() / 4);
                double width = scale == DistributionScale.LOGARITHMIC
                        ? Math.log1p(2 * step / low) : 2 * step;
                minimumWidth = Math.max(minimumWidth, width);
            }
            if (scale == DistributionScale.LINEAR) {
                double hdrWidth = item.unit().toPicoseconds(
                        item.histogram().sizeOfEquivalentValueRange(item.histogram().getMaxValue()));
                minimumWidth = Math.max(minimumWidth, hdrWidth);
            }
        }
        if (minimumWidth == 0) return limit;
        return Math.max(1, Math.min(limit, (int) Math.floor(span / minimumWidth)));
    }

    static long[] counts(LatencySeries series, double min, double max, int bins, DistributionScale scale) {
        boolean log = scale == DistributionScale.LOGARITHMIC;
        double low = log ? Math.log10(min) : min;
        double span = (log ? Math.log10(max) : max) - low;
        long[] counts = new long[bins];
        for (HistogramIterationValue point : series.histogram().recordedValues()) {
            double value = series.unit().toPicoseconds(point.getValueIteratedTo());
            double coordinate = log ? Math.log10(value) : value;
            int index = Math.max(0, Math.min(bins - 1, (int) ((coordinate - low) / span * bins)));
            counts[index] += point.getCountAtValueIteratedTo();
        }
        return counts;
    }
}
