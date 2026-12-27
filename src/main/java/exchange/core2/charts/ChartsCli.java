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

import java.nio.file.Path;
import java.nio.file.Files;
import java.util.Locale;
import java.util.Arrays;
import java.util.List;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.stream.Stream;

/** Command line entry point for generating both PNG views from a CSV export. */
public final class ChartsCli {
    private ChartsCli() { }

    public static void main(String[] args) throws Exception {
        if (args.length > 0 && args[0].equals("--lines")) {
            lines(Arrays.copyOfRange(args, 1, args.length));
            return;
        }
        if (args.length > 0 && args[0].equals("--gradient")) {
            gradient(Arrays.copyOfRange(args, 1, args.length));
            return;
        }
        boolean comparison = false;
        DistributionStyle distributionStyle = null;
        List<String> positional = new ArrayList<>();
        for (String arg : args) {
            if (arg.equals("--compare")) {
                comparison = true;
            } else if (arg.equals("--histogram")) {
                distributionStyle = DistributionStyle.HISTOGRAM;
            } else if (arg.equals("--density")) {
                distributionStyle = DistributionStyle.DENSITY;
            } else if (arg.equals("--ridgeline")) {
                distributionStyle = DistributionStyle.RIDGELINE;
            } else {
                positional.add(arg);
            }
        }
        String[] pos = positional.toArray(String[]::new);
        if (pos.length < 2 || pos.length > 7) {
            System.err.println("Usage: ChartsCli [--compare] [--histogram|--density|--ridgeline] <input.csv|directory> <output-prefix|directory> [title] [smooth|sharp] [linear|logarithmic] [balanced|tail|full] [histogram|density|ridgeline]");
            System.exit(2);
        }
        Path input = Path.of(pos[0]);
        Path prefix = Path.of(pos[1]);
        String title = pos.length >= 3 ? pos[2] : null;
        TextRendering textRendering = pos.length >= 4
                ? TextRendering.valueOf(pos[3].toUpperCase(Locale.ROOT)) : TextRendering.SMOOTH;
        DistributionScale distributionScale = pos.length >= 5
                ? DistributionScale.valueOf(pos[4].toUpperCase(Locale.ROOT)) : DistributionScale.LINEAR;
        PercentileRange percentileRange = pos.length >= 6
                ? PercentileRange.valueOf(pos[5].toUpperCase(Locale.ROOT)) : PercentileRange.BALANCED;
        if (pos.length == 7) {
            distributionStyle = DistributionStyle.valueOf(pos[6].toUpperCase(Locale.ROOT));
        }
        if (distributionStyle == null) {
            distributionStyle = DistributionStyle.HISTOGRAM;
        }
        if (comparison) {
            if (!Files.isDirectory(input)) throw new IllegalArgumentException("--compare requires a CSV directory");
            List<LatencySeries> series = new ArrayList<>();
            for (Path csv : csvFiles(input)) {
                series.add(new LatencySeries(baseName(csv), VivadoCsv.read(csv), LatencyUnit.PICOSECONDS));
            }
            LatencyCharts.writeComparisonPng(series, ChartType.DISTRIBUTION,
                    Path.of(prefix + "-distribution.png"), title, textRendering, distributionScale, percentileRange, distributionStyle);
            LatencyCharts.writeComparisonPng(series, ChartType.PERCENTILES,
                    Path.of(prefix + "-percentiles.png"), title, textRendering, distributionScale, percentileRange, distributionStyle);
            System.out.printf("%d series: %s%n", series.size(), prefix);
        } else if (Files.isDirectory(input)) {
            for (Path csv : csvFiles(input)) {
                render(csv, prefix.resolve(baseName(csv)), title, textRendering, distributionScale, percentileRange, distributionStyle);
            }
        } else {
            render(input, prefix, title, textRendering, distributionScale, percentileRange, distributionStyle);
        }
    }

    /**
     * --lines input.csv output.png title kind x-label y-label log|linear; CSV columns: series,x,y (y in picoseconds
     * for log), series appear in the order of their first row.
     */
    private static void lines(String[] args) throws Exception {
        if (args.length != 7) {
            System.err.println("Usage: ChartsCli --lines <series,x,y.csv> <output.png> <title> <kind> <x-label> <y-label> <log|linear>");
            System.exit(2);
        }
        Map<String, List<double[]>> points = new LinkedHashMap<>();
        for (String line : Files.readAllLines(Path.of(args[0]))) {
            String[] f = line.split(",");
            if (f.length != 3 || f[0].equals("series")) continue;
            points.computeIfAbsent(f[0], k -> new ArrayList<>())
                    .add(new double[] { Double.parseDouble(f[1]), Double.parseDouble(f[2]) });
        }
        List<LatencyCharts.LineSeries> series = new ArrayList<>();
        points.forEach((name, p) -> series.add(new LatencyCharts.LineSeries(name,
                p.stream().mapToDouble(v -> v[0]).toArray(), p.stream().mapToDouble(v -> v[1]).toArray())));
        LatencyCharts.writeLinePng(series, Path.of(args[1]), args[2], args[3], args[4], args[5], args[6].equals("log"));
        System.out.printf("%d series: %s%n", series.size(), args[1]);
    }

    /**
     * --gradient directory output.png title kind [top-us]; the directory holds one rate.csv per offered rate
     * (commands per second) with the columns latency_ns,count. top-us is the top of the time axis: slower samples
     * run out of the plot.
     */
    private static void gradient(String[] args) throws Exception {
        if (args.length < 4 || args.length > 5) {
            System.err.println("Usage: ChartsCli --gradient <directory of rate.csv> <output.png> <title> <kind> [top-us]");
            System.exit(2);
        }
        double topPs = args.length == 5 ? Double.parseDouble(args[4]) * 1e6 : 0;
        List<LatencyCharts.LoadPoint> points = new ArrayList<>();
        for (Path csv : csvFiles(Path.of(args[0]))) {
            double rate = Double.parseDouble(baseName(csv));
            Histogram histogram = new Histogram(3);
            histogram.setAutoResize(true);
            for (String line : Files.readAllLines(csv)) {
                if (line.isBlank() || line.startsWith("latency_ns")) continue;
                String[] f = line.split(",");
                histogram.recordValueWithCount(Long.parseLong(f[0].trim()), Long.parseLong(f[1].trim()));
            }
            points.add(new LatencyCharts.LoadPoint(rate / 1e6, histogram, LatencyUnit.NANOSECONDS));
        }
        LatencyCharts.writeGradientPng(points, Path.of(args[1]), args[2], args[3], "Offered load, M commands/s", topPs);
        System.out.printf("%d loads: %s%n", points.size(), args[1]);
    }

    private static List<Path> csvFiles(Path directory) throws Exception {
        try (Stream<Path> files = Files.list(directory)) {
            return files.filter(Files::isRegularFile)
                    .filter(p -> p.getFileName().toString().endsWith(".csv")).sorted().toList();
        }
    }

    private static String baseName(Path input) {
        return input.getFileName().toString().replaceFirst("\\.csv$", "");
    }

    private static void render(Path input, Path prefix, String title, TextRendering textRendering,
                               DistributionScale distributionScale, PercentileRange percentileRange,
                               DistributionStyle distributionStyle) throws Exception {
        if (title == null) title = baseName(input);
        Histogram histogram = VivadoCsv.read(input);
        LatencyCharts.writePng(histogram, LatencyUnit.PICOSECONDS, ChartType.DISTRIBUTION,
                Path.of(prefix + "-distribution.png"), title, textRendering, distributionScale, percentileRange, distributionStyle);
        LatencyCharts.writePng(histogram, LatencyUnit.PICOSECONDS, ChartType.PERCENTILES,
                Path.of(prefix + "-percentiles.png"), title, textRendering, distributionScale, percentileRange, distributionStyle);
        System.out.printf("%s: %,d samples%n", input, histogram.getTotalCount());
    }
}
