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
import org.junit.Test;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Arrays;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

public class ChartsTest {
    @Test
    public void percentileAxesRoundTripAndBalancedBodyIsLinear() {
        for (PercentileRange range : PercentileRange.values()) {
            PercentileAxis axis = new PercentileAxis(range, 100_000);
            assertEquals(range.start, axis.percentileAt(0), 0.000001);
            assertEquals(99.999, axis.percentileAt(1), 0.000001);
            for (double fraction : new double[] { 0.05, 0.1, 0.2, 0.3, 0.7, 0.99 }) {
                double p = axis.percentileAt(fraction);
                assertEquals(fraction, axis.fractionAtOdds(1 / (1 - p / 100)), 0.000001);
            }
        }
        PercentileAxis balanced = new PercentileAxis(PercentileRange.BALANCED, 100_000);
        assertEquals(25, balanced.percentileAt(0.1), 0.000001);
        assertEquals(50, balanced.percentileAt(0.2), 0.000001);
        assertTrue(balanced.fractionAtOdds(10) > 0.2);
    }

    @Test
    public void adaptiveLogBinsAvoidEmptyBinsBetweenQuantizedBodySamples() {
        Histogram h = new Histogram(3);
        for (int ns = 20; ns <= 180; ns++) h.recordValueWithCount(ns * 1000L, 100);
        LatencySeries item = new LatencySeries("1 ns timing steps", h, LatencyUnit.PICOSECONDS);
        int bins = DistributionBins.binCount(List.of(item), 18_000, 200_000,
                DistributionScale.LOGARITHMIC, 512);
        long[] counts = DistributionBins.counts(item, 18_000, 200_000, bins, DistributionScale.LOGARITHMIC);
        assertEquals(h.getTotalCount(), Arrays.stream(counts).sum());
        int first = 0;
        int last = counts.length - 1;
        while (counts[first] == 0) first++;
        while (counts[last] == 0) last--;
        for (int i = first; i <= last; i++) {
            assertTrue("Timing quantization must not create empty body bins", counts[i] > 0);
        }
    }

    @Test
    public void commonBinsPreserveCountsAndNormalizeUnits() {
        Histogram ns = new Histogram(3);
        ns.recordValueWithCount(100, 4);
        ns.recordValueWithCount(250, 3);
        Histogram ps = new Histogram(3);
        ps.recordValueWithCount(100_000, 4);
        ps.recordValueWithCount(250_000, 3);
        for (DistributionScale scale : DistributionScale.values()) {
            long[] first = DistributionBins.counts(new LatencySeries("ns", ns, LatencyUnit.NANOSECONDS),
                    50_000, 300_000, 10, scale);
            long[] second = DistributionBins.counts(new LatencySeries("ps", ps, LatencyUnit.PICOSECONDS),
                    50_000, 300_000, 10, scale);
            assertArrayEquals(first, second);
            assertEquals(7, Arrays.stream(first).sum());
        }
    }

    @Test
    public void comparisonRendersBothChartsWithALegendBelowThePlot() throws Exception {
        Histogram ns = new Histogram(3);
        ns.recordValueWithCount(50, 5);
        ns.recordValueWithCount(100, 5);
        Histogram us = new Histogram(3);
        us.recordValueWithCount(1, 10);
        List<LatencySeries> series = List.of(new LatencySeries("Nanoseconds", ns, LatencyUnit.NANOSECONDS),
                new LatencySeries("Microseconds", us, LatencyUnit.MICROSECONDS),
                new LatencySeries("Duplicate nanoseconds", ns, LatencyUnit.NANOSECONDS));
        for (ChartType type : ChartType.values()) {
            Path output = Files.createTempFile("comparison", ".png");
            try {
                LatencyCharts.writeComparisonPng(series, type, output, "Comparison", TextRendering.SMOOTH,
                        DistributionScale.LINEAR, PercentileRange.FULL);
                BufferedImage image = ImageIO.read(output.toFile());
                assertEquals(1800, image.getWidth());
                assertEquals(1200, image.getHeight());
                assertNotEquals(image.getRGB(0, 0), image.getRGB(136, 1079));
                assertEquals(10, ns.getTotalCount());
                assertEquals(10, us.getTotalCount());
            } finally {
                Files.deleteIfExists(output);
            }
        }
    }

    @Test
    public void interpolatesCumulativeBucketsWithoutRoundingLatency() {
        Histogram h = new Histogram(3);
        h.recordValueWithCount(100, 2);
        h.recordValueWithCount(200, 2);
        InterpolatedPercentiles curve = new InterpolatedPercentiles(h, LatencyUnit.NANOSECONDS);
        assertEquals(100_000, curve.valueAt(50), 0.001);
        assertEquals(150_000, curve.valueAt(75), 0.001);
        assertEquals(175_500, curve.valueAt(87.75), 0.001);
        assertEquals(200_000, curve.valueAt(100), 0.001);
    }

    @Test
    public void readsVivadoAndSkipsInvalidSamples() throws Exception {
        Path csv = Files.createTempFile("latency", ".csv");
        try {
            Files.writeString(csv, "Sample in Buffer,core_inst/lat_sample_ps[31:0],core_inst/lat_sample_valid\n"
                    + "Radix - UNSIGNED,UNSIGNED,HEX\n0,55000,1\n1,123000,0\n2,56000,1\n", StandardCharsets.UTF_8);
            Histogram h = VivadoCsv.read(csv);
            assertEquals(2, h.getTotalCount());
            assertEquals(1, h.getCountAtValue(55_000));
            assertEquals(1, h.getCountAtValue(56_000));
            assertEquals(0, h.getCountAtValue(123_000));
        } finally {
            Files.deleteIfExists(csv);
        }
    }

    @Test
    public void rendersBothViewsFromHdrHistogram() throws Exception {
        Histogram h = new Histogram(1, 1_000_000, 3);
        h.recordValueWithCount(50_000, 300);
        h.recordValueWithCount(65_000, 100);
        h.recordValue(100_000);
        Path distribution = Files.createTempFile("distribution", ".png");
        Path percentiles = Files.createTempFile("percentiles", ".png");
        Path logarithmic = Files.createTempFile("logarithmic", ".png");
        try {
            LatencyCharts.writePng(h, LatencyUnit.PICOSECONDS, ChartType.DISTRIBUTION, distribution, "Test");
            LatencyCharts.writePng(h, LatencyUnit.PICOSECONDS, ChartType.PERCENTILES, percentiles, "Test");
            LatencyCharts.writePng(h, LatencyUnit.PICOSECONDS, ChartType.DISTRIBUTION, logarithmic,
                    "Logarithmic", TextRendering.SHARP, DistributionScale.LOGARITHMIC);
            assertEquals(1800, ImageIO.read(logarithmic.toFile()).getWidth());
            BufferedImage image = ImageIO.read(distribution.toFile());
            assertEquals(1800, image.getWidth());
            assertEquals(1200, image.getHeight());
            assertNotEquals(image.getRGB(50, 50), image.getRGB(500, 500));
            BufferedImage percentileImage = ImageIO.read(percentiles.toFile());
            assertEquals(1800, percentileImage.getWidth());
            int top = percentileImage.getHeight();
            int bottom = 0;
            for (int y = 172; y < 1080; y++) {
                for (int x = 126; x < 1736; x++) {
                    int rgb = percentileImage.getRGB(x, y);
                    int red = (rgb >>> 16) & 255;
                    int green = (rgb >>> 8) & 255;
                    int blue = rgb & 255;
                    if (red < 130 && green > 170 && blue > 180) {
                        top = Math.min(top, y);
                        bottom = Math.max(bottom, y);
                    }
                }
            }
            assertTrue("Percentile curve should use most of the plot height", bottom - top >= 650);
        } finally {
            Files.deleteIfExists(distribution);
            Files.deleteIfExists(percentiles);
            Files.deleteIfExists(logarithmic);
        }
    }

    @Test
    public void rejectsEmptyHistogram() throws Exception {
        Histogram h = new Histogram(3);
        Path output = Files.createTempFile("empty", ".png");
        try {
            assertThrows(IllegalArgumentException.class, () ->
                    LatencyCharts.writePng(h, LatencyUnit.NANOSECONDS, ChartType.PERCENTILES, output, "Empty"));
            assertThrows(IllegalArgumentException.class, () ->
                    LatencyCharts.writeComparisonPng(List.of(), ChartType.DISTRIBUTION, output, "Empty"));
        } finally {
            Files.deleteIfExists(output);
        }
    }

    @Test
    public void kernelDensitySmoothsQuantizedSamplesAndPreservesProbabilityMass() {
        Histogram h = new Histogram(3);
        // Simulate 10ns discrete timer steps around 200ns..400ns
        for (int ns = 200; ns <= 400; ns += 10) {
            double weight = Math.exp(-0.5 * Math.pow((ns - 300.0) / 40.0, 2));
            h.recordValueWithCount(ns, Math.max(10, Math.round(weight * 10_000)));
        }
        LatencySeries series = new LatencySeries("Quantized 10ns", h, LatencyUnit.NANOSECONDS);
        double minPs = 150_000;
        double maxPs = 500_000;
        KernelDensity.Curve logCurve = KernelDensity.evaluate(series, minPs, maxPs, 600, DistributionScale.LOGARITHMIC);
        double dLog = logCurve.grid()[1] - logCurve.grid()[0];
        double integralLog = Arrays.stream(logCurve.density()).sum() * dLog;
        assertEquals(1.0, integralLog, 0.03);

        // Verify the curve is unimodal without comb dips between 240ns and 360ns
        int peakIdx = 0;
        for (int i = 1; i < logCurve.density().length; i++) {
            if (logCurve.density()[i] > logCurve.density()[peakIdx]) peakIdx = i;
        }
        for (int i = 1; i < peakIdx; i++) {
            assertTrue("Density should rise monotonically before the mode",
                    logCurve.density()[i] >= logCurve.density()[i - 1] - 1e-6);
        }

        KernelDensity.Curve linCurve = KernelDensity.evaluate(series, minPs, maxPs, 600, DistributionScale.LINEAR);
        double dLin = linCurve.grid()[1] - linCurve.grid()[0];
        double integralLin = Arrays.stream(linCurve.density()).sum() * dLin;
        assertEquals(1.0, integralLin, 0.03);
    }

    @Test
    public void rendersDensityAndRidgelineCharts() throws Exception {
        Histogram fast = new Histogram(3);
        Histogram slow = new Histogram(3);
        for (int ns = 40; ns <= 120; ns++) {
            fast.recordValueWithCount(ns, Math.max(1, 500 - Math.abs(ns - 70) * 10));
        }
        fast.recordValue(1_200); // extreme outlier to exercise linear tail clipping
        for (int ns = 150; ns <= 450; ns += 5) {
            slow.recordValueWithCount(ns, Math.max(1, 300 - Math.abs(ns - 280) * 2));
        }
        List<LatencySeries> series = List.of(
                new LatencySeries("Fast path", fast, LatencyUnit.NANOSECONDS),
                new LatencySeries("Slow path", slow, LatencyUnit.NANOSECONDS));

        for (DistributionStyle style : new DistributionStyle[] { DistributionStyle.DENSITY, DistributionStyle.RIDGELINE }) {
            for (DistributionScale scale : DistributionScale.values()) {
                Path singleOut = Files.createTempFile("single-" + style + "-" + scale, ".png");
                Path cmpOut = Files.createTempFile("cmp-" + style + "-" + scale, ".png");
                try {
                    LatencyCharts.writePng(fast, LatencyUnit.NANOSECONDS, ChartType.DISTRIBUTION, singleOut,
                            "Single " + style, TextRendering.SMOOTH, scale, PercentileRange.BALANCED, style);
                    LatencyCharts.writeComparisonPng(series, ChartType.DISTRIBUTION, cmpOut,
                            "Compare " + style, TextRendering.SMOOTH, scale, PercentileRange.BALANCED, style);
                    BufferedImage singleImg = ImageIO.read(singleOut.toFile());
                    BufferedImage cmpImg = ImageIO.read(cmpOut.toFile());
                    assertEquals(1800, singleImg.getWidth());
                    assertEquals(1200, singleImg.getHeight());
                    assertEquals(1800, cmpImg.getWidth());
                    assertEquals(1200, cmpImg.getHeight());
                } finally {
                    Files.deleteIfExists(singleOut);
                    Files.deleteIfExists(cmpOut);
                }
            }
        }
    }

    /** Latency grows evenly with the number of nines: p50 1.32 us, p99 6.3 us, p99.9 15.8 us, max 100 us. */
    private static Histogram tail(int scale) {
        Histogram h = new Histogram(3);
        int samples = 100_000;
        for (int i = 0; i < samples; i++) {
            h.recordValue(Math.round(scale * 1_000 * Math.pow(10, -Math.log10(1 - i / (double) samples) / 2.5)));
        }
        return h;
    }

    @Test
    public void gradientBarsMarkExactPercentilesAndRunOutOfTheTop() throws Exception {
        Histogram normal = tail(1);
        Path png = Files.createTempFile("gradient", ".png");
        try {
            double topNs = 200_000;
            // the loads are given out of order on purpose
            LatencyCharts.writeGradientPng(List.of(
                    new LatencyCharts.LoadPoint(2, tail(50), LatencyUnit.NANOSECONDS),
                    new LatencyCharts.LoadPoint(1, normal, LatencyUnit.NANOSECONDS)),
                    png, "Gradient", "LATENCY VS LOAD", "Load", topNs * 1_000);
            BufferedImage image = ImageIO.read(png.toFile());
            assertEquals(1800, image.getWidth());
            assertEquals(1200, image.getHeight());
            // plot: x 126..1736, y 172..950; the axis starts at p1 / 1.25, loads 1 and 2 are at 1/3 and 2/3
            int x = 126 + 1610 / 3;
            int saturatedX = 126 + 2 * 1610 / 3;
            double lowNs = normal.getValueAtPercentile(1) / 1.25;
            int[][] expected = { { 50, 46, 204, 113 }, { 99, 255, 221, 51 } };
            for (int[] e : expected) {
                double value = normal.getValueAtPercentile(e[0]);
                int y = (int) Math.round(950 - Math.log(value / lowNs) / Math.log(topNs / lowNs) * 778);
                boolean marked = false;
                for (int row = y - 2; row <= y + 1; row++) marked |= near(image.getRGB(x, row), 13, 21, 32, 25);
                assertTrue("mark at p" + e[0], marked);
                assertTrue("color at p" + e[0], near(image.getRGB(x, y + 4), e[1], e[2], e[3], 40));
            }
            assertTrue("free space above the bar", near(image.getRGB(x, 180), 13, 21, 32, 40));
            assertTrue("a saturated bar reaches the top", !near(image.getRGB(saturatedX, 175), 13, 21, 32, 60));
            assertTrue("and is clipped there", near(image.getRGB(saturatedX, 168), 9, 14, 22, 10));
        } finally {
            Files.deleteIfExists(png);
        }
    }

    private static boolean near(int rgb, int red, int green, int blue, int tolerance) {
        return Math.abs((rgb >> 16 & 255) - red) <= tolerance && Math.abs((rgb >> 8 & 255) - green) <= tolerance
                && Math.abs((rgb & 255) - blue) <= tolerance;
    }

    @Test
    public void gradientHandlesDegenerateInput() throws Exception {
        Histogram one = new Histogram(3);
        one.recordValue(500);
        Histogram same = new Histogram(3);
        same.recordValueWithCount(500, 1_000);
        Path png = Files.createTempFile("gradient", ".png");
        try {
            for (Histogram h : List.of(one, same)) {
                LatencyCharts.writeGradientPng(List.of(new LatencyCharts.LoadPoint(1, h, LatencyUnit.NANOSECONDS)),
                        png, "One value", "LATENCY VS LOAD", "Load", 0);
                assertEquals(1800, ImageIO.read(png.toFile()).getWidth());
            }
            LatencyCharts.LoadPoint point = new LatencyCharts.LoadPoint(1, same, LatencyUnit.NANOSECONDS);
            assertThrows(IllegalArgumentException.class,
                    () -> LatencyCharts.writeGradientPng(List.of(), png, "", "", "", 0));
            assertThrows(IllegalArgumentException.class,
                    () -> LatencyCharts.writeGradientPng(List.of(point, point), png, "", "", "", 0));
            assertThrows(IllegalArgumentException.class,
                    () -> LatencyCharts.writeGradientPng(List.of(point), png, "", "", "", 1));
        } finally {
            Files.deleteIfExists(png);
        }
    }

    @Test
    public void cliDrawsGradientFromCountedCsvFiles() throws Exception {
        Path directory = Files.createTempDirectory("rates");
        Path png = directory.resolve("out.png");
        try {
            Files.writeString(directory.resolve("500000.csv"), "latency_ns,count\n900,50\n1500,49\n20000,1\n");
            Files.writeString(directory.resolve("1000000.csv"), "latency_ns,count\n1000,50\n2500,49\n30000,1\n");
            ChartsCli.main(new String[] { "--gradient", directory.toString(), png.toString(), "CLI", "LOAD", "100" });
            assertEquals(1800, ImageIO.read(png.toFile()).getWidth());
        } finally {
            for (String file : List.of("500000.csv", "1000000.csv", "out.png")) {
                Files.deleteIfExists(directory.resolve(file));
            }
            Files.delete(directory);
        }
    }
}
