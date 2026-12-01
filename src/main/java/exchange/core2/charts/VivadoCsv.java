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

import java.io.BufferedReader;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;

/** Reads raw latency samples from Vivado ILA exports or a simple latency CSV column. */
public final class VivadoCsv {
    private VivadoCsv() { }

    /**
     * Returns a histogram whose values are picoseconds. Supported headers include
     * {@code lat_sample_ps}, {@code ila_lat_lo}, and {@code latency_ps/ns/us/ms}.
     * Rows with a zero {@code *_valid} field are ignored.
     */
    public static Histogram read(Path path) throws IOException {
        try (BufferedReader reader = Files.newBufferedReader(path, StandardCharsets.UTF_8)) {
            String header = reader.readLine();
            if (header == null) {
                throw new IOException("Empty CSV: " + path);
            }
            String[] names = header.split(",", -1);
            int valueColumn = -1;
            int validColumn = -1;
            long multiplier = 1;
            for (int i = 0; i < names.length; i++) {
                String name = names[i].trim().toLowerCase(Locale.ROOT);
                if (name.endsWith("lat_sample_ps[31:0]") || name.endsWith("ila_lat_lo[31:0]")
                        || name.equals("latency_ps") || name.equals("value_ps")) {
                    valueColumn = i;
                    multiplier = 1;
                } else if (name.equals("latency_ns") || name.equals("value_ns")) {
                    valueColumn = i;
                    multiplier = 1_000;
                } else if (name.equals("latency_us") || name.equals("value_us")) {
                    valueColumn = i;
                    multiplier = 1_000_000;
                } else if (name.equals("latency_ms") || name.equals("value_ms")) {
                    valueColumn = i;
                    multiplier = 1_000_000_000;
                }
                if (name.endsWith("lat_sample_valid") || name.endsWith("ila_lat_valid")) {
                    validColumn = i;
                }
            }
            if (valueColumn < 0) {
                throw new IOException("No supported latency column in " + path);
            }
            Histogram histogram = new Histogram(3);
            histogram.setAutoResize(true);
            String line;
            int lineNumber = 1;
            while ((line = reader.readLine()) != null) {
                lineNumber++;
                if (line.isBlank() || line.startsWith("Radix -")) {
                    continue;
                }
                String[] fields = line.split(",", -1);
                if (fields.length <= valueColumn || (validColumn >= 0 && fields.length <= validColumn)) {
                    throw new IOException("Missing CSV field at " + path + ":" + lineNumber);
                }
                if (validColumn >= 0 && !fields[validColumn].trim().equals("1")) {
                    continue;
                }
                try {
                    long value = Math.multiplyExact(Long.parseLong(fields[valueColumn].trim()), multiplier);
                    if (value <= 0) {
                        throw new NumberFormatException("latency must be positive");
                    }
                    histogram.recordValue(value);
                } catch (NumberFormatException | ArithmeticException e) {
                    throw new IOException("Invalid latency at " + path + ":" + lineNumber, e);
                }
            }
            if (histogram.getTotalCount() == 0) {
                throw new IOException("No valid positive latency samples in " + path);
            }
            return histogram;
        }
    }
}
