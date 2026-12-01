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

/** Unit of the integer values recorded in a HDR Histogram. */
public enum LatencyUnit {
    PICOSECONDS(1), NANOSECONDS(1_000), MICROSECONDS(1_000_000), MILLISECONDS(1_000_000_000);

    private final long picoseconds;

    LatencyUnit(long picoseconds) {
        this.picoseconds = picoseconds;
    }

    public double toPicoseconds(long value) {
        return (double) value * picoseconds;
    }
}
