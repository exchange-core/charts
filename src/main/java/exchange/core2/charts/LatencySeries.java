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

import java.util.Objects;

/** A named latency histogram with its recording unit, used in comparison charts. */
public record LatencySeries(String name, Histogram histogram, LatencyUnit unit) {
    public LatencySeries {
        Objects.requireNonNull(name, "name");
        Objects.requireNonNull(histogram, "histogram");
        Objects.requireNonNull(unit, "unit");
        if (name.isBlank()) throw new IllegalArgumentException("Series name must not be blank");
    }
}
