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

/** Bidirectional mapping of quantiles to a continuous chart axis. */
final class PercentileAxis {
    private static final double BODY_FRACTION = 0.2;
    private final PercentileRange range;
    private final double oddsMax;
    private final double oddsMin;

    PercentileAxis(PercentileRange range, double oddsMax) {
        this.range = range;
        this.oddsMax = oddsMax;
        this.oddsMin = 1 / (1 - range.start / 100);
    }

    double oddsMin() { return oddsMin; }
    double oddsMax() { return oddsMax; }

    double fractionAtOdds(double odds) {
        if (range != PercentileRange.BALANCED) {
            return Math.log(odds / oddsMin) / Math.log(oddsMax / oddsMin);
        }
        if (odds <= 2) return BODY_FRACTION * 2 * (1 - 1 / odds);
        return BODY_FRACTION + (1 - BODY_FRACTION) * Math.log(odds / 2) / Math.log(oddsMax / 2);
    }

    double percentileAt(double fraction) {
        if (range == PercentileRange.BALANCED && fraction <= BODY_FRACTION) {
            return 50 * fraction / BODY_FRACTION;
        }
        double odds = range == PercentileRange.BALANCED
                ? 2 * Math.pow(oddsMax / 2, (fraction - BODY_FRACTION) / (1 - BODY_FRACTION))
                : oddsMin * Math.pow(oddsMax / oddsMin, fraction);
        return 100 * (1 - 1 / odds);
    }
}
