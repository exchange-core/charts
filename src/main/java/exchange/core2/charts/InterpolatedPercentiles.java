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
import java.util.List;

/** Piecewise linear quantile curve through the cumulative HDR bucket boundaries. */
final class InterpolatedPercentiles {
    private record Point(double percentile, double latency) { }

    private final List<Point> points = new ArrayList<>();

    InterpolatedPercentiles(Histogram histogram, LatencyUnit unit) {
        points.add(new Point(0, unit.toPicoseconds(histogram.getMinValue())));
        long cumulative = 0;
        for (HistogramIterationValue bucket : histogram.recordedValues()) {
            cumulative += bucket.getCountAtValueIteratedTo();
            points.add(new Point(100.0 * cumulative / histogram.getTotalCount(),
                    unit.toPicoseconds(bucket.getValueIteratedTo())));
        }
    }

    double valueAt(double percentile) {
        if (percentile < 0 || percentile > 100 || !Double.isFinite(percentile)) {
            throw new IllegalArgumentException("Percentile must be in [0, 100]");
        }
        int left = 0;
        int right = points.size() - 1;
        while (right - left > 1) {
            int middle = (left + right) >>> 1;
            if (points.get(middle).percentile() < percentile) left = middle;
            else right = middle;
        }
        Point low = points.get(left);
        Point high = points.get(right);
        double fraction = (percentile - low.percentile()) / (high.percentile() - low.percentile());
        return low.latency() + fraction * (high.latency() - low.latency());
    }
}
