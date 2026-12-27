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

import javax.imageio.ImageIO;
import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.FontMetrics;
import java.awt.GradientPaint;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.Shape;
import java.awt.geom.Path2D;
import java.awt.geom.Rectangle2D;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;
import java.util.Comparator;
import java.util.Objects;
import java.util.ArrayList;
import java.util.List;
import java.util.Collections;
import java.util.Random;

/** Renders HDR Histogram latency distributions and percentile curves as dark PNG charts. */
public final class LatencyCharts {
    private static final int WIDTH = 1800;
    private static final int HEIGHT = 1200;
    private static final int SUPERSAMPLING = 2;
    private static final int LEFT = 126;
    private static final int RIDGE_LEFT = 360;
    private static final int RIGHT = 64;
    private static final int TOP = 172;
    private static final int BOTTOM = 120;
    private static final Color BACKGROUND = new Color(9, 14, 22);
    private static final Color PLOT = new Color(13, 21, 32);
    private static final Color TEXT = new Color(227, 235, 244);
    private static final Color MUTED = new Color(145, 164, 184);
    private static final Color GRID = new Color(43, 58, 75);
    private static final Color SUBGRID = new Color(32, 45, 60);
    private static final Color FINE_GRID = new Color(25, 37, 51);
    private static final Color ACCENT = new Color(77, 205, 224);

    private final int chartHeight;
    private final int plotLeft;

    private LatencyCharts(int chartHeight) {
        this(chartHeight, LEFT);
    }

    private LatencyCharts(int chartHeight, int plotLeft) {
        this.chartHeight = chartHeight;
        this.plotLeft = plotLeft;
    }

    /** Writes all named histograms on shared axes, with a two-column legend below the plot. */
    public static void writeComparisonPng(List<LatencySeries> series, ChartType type, Path output,
                                          String title) throws IOException {
        writeComparisonPng(series, type, output, title, TextRendering.SMOOTH,
                DistributionScale.LINEAR, PercentileRange.BALANCED);
    }

    /** Writes a comparison with shared axes, reproducible random colors, and per-series statistics. */
    public static void writeComparisonPng(List<LatencySeries> series, ChartType type, Path output,
                                          String title, TextRendering textRendering,
                                          DistributionScale distributionScale, PercentileRange percentileRange)
            throws IOException {
        writeComparisonPng(series, type, output, title, textRendering, distributionScale,
                percentileRange, DistributionStyle.HISTOGRAM);
    }

    /** Writes a comparison chart with the selected distribution rendering style. */
    public static void writeComparisonPng(List<LatencySeries> series, ChartType type, Path output,
                                          String title, TextRendering textRendering,
                                          DistributionScale distributionScale, PercentileRange percentileRange,
                                          DistributionStyle distributionStyle)
            throws IOException {
        series = List.copyOf(series);
        if (series.isEmpty()) throw new IllegalArgumentException("At least one series is required");
        Objects.requireNonNull(type, "type");
        Objects.requireNonNull(output, "output");
        Objects.requireNonNull(textRendering, "textRendering");
        Objects.requireNonNull(distributionScale, "distributionScale");
        Objects.requireNonNull(percentileRange, "percentileRange");
        Objects.requireNonNull(distributionStyle, "distributionStyle");
        long total = 0;
        for (LatencySeries item : series) {
            validateHistogram(item.histogram());
            total = Math.addExact(total, item.histogram().getTotalCount());
        }
        List<Color> colors = seriesColors(series.size());
        int[] lineStyles = seriesLineStyles(series);
        boolean ridgeline = type == ChartType.DISTRIBUTION && distributionStyle == DistributionStyle.RIDGELINE;
        LegendLayout legend = null;
        LatencyCharts renderer;
        if (ridgeline) {
            renderer = new LatencyCharts(HEIGHT, RIDGE_LEFT);
            if ((renderer.plotHeight() - 40) / (double) series.size() < 38) {
                throw new IllegalArgumentException("Too many series for an 1800x1200 ridgeline chart; use fewer series");
            }
        } else {
            BufferedImage probe = new BufferedImage(1, 1, BufferedImage.TYPE_INT_RGB);
            Graphics2D measure = probe.createGraphics();
            try {
                measure.setFont(ChartFonts.at(16));
                legend = legendLayout(measure.getFontMetrics(), series);
            } finally {
                measure.dispose();
            }
            renderer = new LatencyCharts(HEIGHT - legend.height());
            if (renderer.plotHeight() < 240) {
                throw new IllegalArgumentException("Legend is too large for an 1800x1200 chart; use fewer series or shorter names");
            }
        }
        int sampling = textRendering == TextRendering.SHARP ? 1 : SUPERSAMPLING;
        BufferedImage image = new BufferedImage(WIDTH * sampling, HEIGHT * sampling, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = image.createGraphics();
        try {
            g.scale(sampling, sampling);
            renderer.prepareGraphics(g, textRendering, HEIGHT);
            String resolvedTitle = title == null || title.isBlank() ? "Latency comparison" : title;
            String baseStats = String.format(Locale.ROOT, "%d measurements     %,d samples in total",
                    series.size(), total);
            if (type == ChartType.DISTRIBUTION) {
                if (distributionStyle == DistributionStyle.RIDGELINE) {
                    Bounds bounds = distributionBounds(series, distributionScale, true);
                    String stats = appendClippedNote(baseStats, bounds);
                    renderer.drawHeading(g, "LATENCY DENSITY (RIDGELINE)", resolvedTitle, stats);
                    renderer.drawRidgelineDistributions(g, series, colors, distributionScale, bounds);
                } else if (distributionStyle == DistributionStyle.DENSITY) {
                    Bounds bounds = distributionBounds(series, distributionScale, true);
                    String stats = appendClippedNote(baseStats, bounds);
                    renderer.drawHeading(g, "LATENCY DENSITY", resolvedTitle, stats);
                    renderer.drawDensityDistributions(g, series, colors, lineStyles, distributionScale, bounds, true);
                } else {
                    renderer.drawHeading(g, type, resolvedTitle, baseStats);
                    renderer.drawDistributions(g, series, colors, lineStyles, distributionScale, true);
                }
            } else {
                renderer.drawHeading(g, type, resolvedTitle, baseStats);
                renderer.drawPercentileSeries(g, series, colors, lineStyles, percentileRange, true);
            }
            if (legend != null) {
                renderer.drawLegend(g, series, colors, lineStyles, legend);
            }
        } finally {
            g.dispose();
        }
        savePng(image, output, sampling);
    }

    /** A named polyline; for a logarithmic time axis y values are picoseconds. */
    public record LineSeries(String name, double[] x, double[] y) { }

    /**
     * One line per series through its points: linear x axis, y either a logarithmic time axis (values in
     * picoseconds) or a linear axis starting at zero.
     */
    public static void writeLinePng(List<LineSeries> series, Path output, String title, String kind,
                                    String xLabel, String yLabel, boolean logTimeY) throws IOException {
        series = List.copyOf(series);
        if (series.isEmpty()) throw new IllegalArgumentException("At least one series is required");
        double xMin = Double.MAX_VALUE, xMax = -Double.MAX_VALUE, yMin = Double.MAX_VALUE, yMax = -Double.MAX_VALUE;
        for (LineSeries s : series) {
            for (int i = 0; i < s.x().length; i++) {
                xMin = Math.min(xMin, s.x()[i]);
                xMax = Math.max(xMax, s.x()[i]);
                yMin = Math.min(yMin, s.y()[i]);
                yMax = Math.max(yMax, s.y()[i]);
            }
        }
        if (logTimeY && yMin <= 0) throw new IllegalArgumentException("A logarithmic axis needs positive values");
        List<Color> colors = seriesColors(series.size());
        int rows = (series.size() + 1) / 2;
        int legendHeight = 72 + rows * 33;
        LatencyCharts renderer = new LatencyCharts(HEIGHT - legendHeight);
        BufferedImage image = new BufferedImage(WIDTH * SUPERSAMPLING, HEIGHT * SUPERSAMPLING, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = image.createGraphics();
        try {
            g.scale(SUPERSAMPLING, SUPERSAMPLING);
            renderer.prepareGraphics(g, TextRendering.SMOOTH, HEIGHT);
            renderer.drawHeading(g, kind, title, String.format(Locale.ROOT, "%d series", series.size()));
            double xPad = (xMax - xMin) * 0.03;
            double x0 = xMin - xPad;
            double x1 = xMax + xPad;
            // a linear axis ends on a grid step, otherwise the top label lands above the plot
            double yStep = niceStep(yMax * 1.1 / 6);
            double[] yb = logTimeY ? fittedBounds(yMin, yMax) : new double[] { 0, Math.ceil(yMax * 1.1 / yStep) * yStep };
            renderer.drawLinearGridX(g, x0, x1);
            if (logTimeY) {
                renderer.drawTimeGridY(g, yb[0], yb[1]);
            } else {
                renderer.drawLinearCountGridY(g, yb[1], yStep);
            }
            renderer.axisLabels(g, xLabel, yLabel);
            for (int i = 0; i < series.size(); i++) {
                LineSeries s = series.get(i);
                Path2D path = new Path2D.Double();
                g.setColor(colors.get(i));
                for (int p = 0; p < s.x().length; p++) {
                    double px = renderer.plotLeft + (s.x()[p] - x0) / (x1 - x0) * renderer.plotWidth();
                    double py = logTimeY ? renderer.timeYPosition(s.y()[p], yb[0], yb[1])
                            : renderer.plotBottom() - s.y()[p] / yb[1] * renderer.plotHeight();
                    if (p == 0) path.moveTo(px, py); else path.lineTo(px, py);
                    g.fillOval((int) Math.round(px) - 4, (int) Math.round(py) - 4, 8, 8);
                }
                g.setStroke(new BasicStroke(2.5f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
                g.draw(path);
            }
            renderer.drawLineLegend(g, series, colors, rows);
        } finally {
            g.dispose();
        }
        savePng(image, output, SUPERSAMPLING);
    }

    /** One bar of {@link #writeGradientPng}: the latency distribution at one offered load. */
    public record LoadPoint(double load, Histogram histogram, LatencyUnit unit) { }

    // Percentile colors, placed by the number of nines -log10(1 - p); the last color is the maximum.
    private static final double[] GRADIENT_NINES = { 0, Math.log10(2), 1, 2, 3, 4, 5 };
    private static final Color[] GRADIENT_COLORS = { new Color(14, 56, 48), new Color(46, 204, 113),
            new Color(160, 218, 70), new Color(255, 221, 51), new Color(236, 56, 48), new Color(196, 48, 160),
            new Color(88, 54, 176), new Color(26, 38, 104) };
    // Marked percentiles in nines, the most important first: a mark too close to an earlier one is left out.
    private static final double[] GRADIENT_MARKS = { Math.log10(2), 2, 3, 4, 1, 5, 6, 7, 8 };
    private static final int MARK_GAP = 5;
    // Bars start at p1: a few fastest samples would stretch the green part on the logarithmic axis.
    private static final double GRADIENT_START = 1;

    /**
     * Writes one bar per offered load, from p1 to the slowest sample on a logarithmic time axis. The color at
     * every height is the percentile of that latency: green p50, yellow p99, red p99.9, violet p99.999, dark blue max;
     * thin dark marks show the exact p50, p90, p99, p99.9 and so on.
     *
     * @param topPs top of the time axis, picoseconds: bars of saturated loads run out of the plot there;
     *              0 fits the axis to the slowest sample
     */
    public static void writeGradientPng(List<LoadPoint> points, Path output, String title, String kind,
                                        String xLabel, double topPs) throws IOException {
        points = points.stream().sorted(Comparator.comparingDouble(LoadPoint::load)).toList();
        if (points.isEmpty()) throw new IllegalArgumentException("At least one load is required");
        double yMin = Double.MAX_VALUE, yMax = 0, xStep = Double.MAX_VALUE;
        long samples = 0;
        List<InterpolatedPercentiles> curves = new ArrayList<>();
        for (int i = 0; i < points.size(); i++) {
            LoadPoint p = points.get(i);
            validateHistogram(p.histogram());
            InterpolatedPercentiles curve = new InterpolatedPercentiles(p.histogram(), p.unit());
            curves.add(curve);
            yMin = Math.min(yMin, curve.valueAt(GRADIENT_START));
            yMax = Math.max(yMax, curve.valueAt(100));
            samples = Math.max(samples, p.histogram().getTotalCount());
            if (i > 0) xStep = Math.min(xStep, p.load() - points.get(i - 1).load());
        }
        double first = points.get(0).load();
        double last = points.get(points.size() - 1).load();
        if (points.size() == 1) xStep = Math.max(Math.abs(first), 1);
        if (xStep <= 0) throw new IllegalArgumentException("Loads must be distinct");
        LatencyCharts renderer = new LatencyCharts(HEIGHT - 130);
        BufferedImage image = new BufferedImage(WIDTH * SUPERSAMPLING, HEIGHT * SUPERSAMPLING, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = image.createGraphics();
        try {
            g.scale(SUPERSAMPLING, SUPERSAMPLING);
            renderer.prepareGraphics(g, TextRendering.SMOOTH, HEIGHT);
            renderer.drawHeading(g, kind, title, String.format(Locale.ROOT, "%d loads     up to %,d samples each",
                    points.size(), samples));
            double x0 = first - xStep, x1 = last + xStep;
            double low = yMin / 1.25, high = topPs > 0 ? topPs : yMax * 1.25;
            if (high <= low) throw new IllegalArgumentException("The top of the time axis is below the bars");
            renderer.drawLinearGridX(g, x0, x1);
            renderer.drawTimeGridY(g, low, high);
            renderer.axisLabels(g, xLabel, "Latency (log scale)");
            double width = Math.min(xStep / (x1 - x0) * renderer.plotWidth() * 0.76, 60);
            g.setClip(renderer.plotLeft, TOP, renderer.plotWidth(), renderer.plotHeight());
            for (int i = 0; i < points.size(); i++) {
                double center = renderer.plotLeft + (points.get(i).load() - x0) / (x1 - x0) * renderer.plotWidth();
                renderer.drawGradientBar(g, curves.get(i), points.get(i).histogram().getTotalCount(),
                        center - width / 2, width, low, high);
            }
            g.setClip(null);
            renderer.drawGradientLegend(g, maxNines(samples));
        } finally {
            g.dispose();
        }
        savePng(image, output, SUPERSAMPLING);
    }

    private void drawGradientBar(Graphics2D g, InterpolatedPercentiles curve, long samples, double x, double width,
                                 double low, double high) {
        double maxNines = maxNines(samples);
        int steps = 2_000;
        double bottom = timeYPosition(curve.valueAt(GRADIENT_START), low, high);
        double top = Math.min(timeYPosition(curve.valueAt(100), low, high), bottom - 2);
        double rowHeight = 1.0 / SUPERSAMPLING;
        // whole pixels only: antialiased edges between the rows would let the background through and dim the colors
        double left = snap(x);
        double barWidth = snap(x + width) - left;
        int step = 0;
        double y0 = bottom, y1 = bottom;
        // from the bottom up: the percentile whose latency lies at the middle of every pixel row
        for (double y = snap(bottom); y > top; y -= rowHeight) {
            double middle = y - rowHeight / 2;
            while (step < steps && y1 > middle) {
                step++;
                y0 = y1;
                y1 = step == steps ? top
                        : timeYPosition(curve.valueAt(100 * (1 - Math.pow(10, -maxNines * step / steps))), low, high);
            }
            double part = y0 > y1 ? clamp((y0 - middle) / (y0 - y1)) : 1;
            g.setColor(gradientColor(maxNines * (step - 1 + part) / steps, maxNines));
            g.fill(new Rectangle2D.Double(left, y - rowHeight, barWidth, rowHeight));
        }
        g.setColor(PLOT);
        List<Long> marks = new ArrayList<>();
        for (double nines : GRADIENT_MARKS) {
            if (nines > maxNines) continue;
            long y = Math.round(timeYPosition(curve.valueAt(100 * (1 - Math.pow(10, -nines))), low, high));
            if (y - top < MARK_GAP || bottom - y < MARK_GAP
                    || marks.stream().anyMatch(m -> Math.abs(m - y) < MARK_GAP)) continue;
            marks.add(y);
            g.fill(new Rectangle2D.Double(left, y - 1, barWidth, 2));
        }
    }

    private static double maxNines(long samples) {
        return Math.max(1, Math.log10(samples));
    }

    private static double snap(double coordinate) {
        return Math.round(coordinate * SUPERSAMPLING) / (double) SUPERSAMPLING;
    }

    private static double clamp(double value) {
        return Math.max(0, Math.min(1, value));
    }

    private static Color gradientColor(double nines, double maxNines) {
        for (int i = GRADIENT_NINES.length - 1; i >= 0; i--) {
            if (nines < GRADIENT_NINES[i]) continue;
            boolean tail = i == GRADIENT_NINES.length - 1;
            double end = tail ? Math.max(maxNines, GRADIENT_NINES[i] + 0.01) : GRADIENT_NINES[i + 1];
            double t = clamp((nines - GRADIENT_NINES[i]) / (end - GRADIENT_NINES[i]));
            Color a = GRADIENT_COLORS[i];
            Color b = GRADIENT_COLORS[i + 1];
            return new Color((int) Math.round(a.getRed() + (b.getRed() - a.getRed()) * t),
                    (int) Math.round(a.getGreen() + (b.getGreen() - a.getGreen()) * t),
                    (int) Math.round(a.getBlue() + (b.getBlue() - a.getBlue()) * t));
        }
        return GRADIENT_COLORS[0];
    }

    private void drawGradientLegend(Graphics2D g, double maxNines) {
        int y = chartHeight + 44;
        int height = 26;
        int pixels = plotWidth() * SUPERSAMPLING;
        gridLine(g, plotLeft, chartHeight + 3, WIDTH - RIGHT, chartHeight + 3, GRID);
        g.setFont(ChartFonts.at(16));
        g.setColor(MUTED);
        g.drawString("PERCENTILE", plotLeft, chartHeight + 31);
        for (int i = 0; i < pixels; i++) {
            g.setColor(gradientColor(maxNines * i / pixels, maxNines));
            g.fill(new Rectangle2D.Double(plotLeft + i / (double) SUPERSAMPLING, y, 1.0 / SUPERSAMPLING, height));
        }
        g.setColor(PLOT);
        for (double nines : GRADIENT_MARKS) {
            if (nines > maxNines - 0.4) continue;
            g.fill(new Rectangle2D.Double(plotLeft + Math.round(nines / maxNines * plotWidth()) - 1, y, 2, height));
        }
        legendTick(g, 0, "1%", y + height);
        legendTick(g, Math.log10(2) / maxNines, "50%", y + height);
        for (int nines = 1; nines <= maxNines - 0.4; nines++) {
            legendTick(g, nines / maxNines, percentileLabel(Math.pow(10, nines)), y + height);
        }
        legendTick(g, 1, "max", y + height);
    }

    private void legendTick(Graphics2D g, double fraction, String text, int y) {
        int x = plotLeft + (int) Math.round(fraction * plotWidth());
        gridLine(g, x, y, x, y + 6, MUTED);
        g.setFont(ChartFonts.at(18));
        g.setColor(TEXT);
        g.drawString(text, x - g.getFontMetrics().stringWidth(text) / 2, y + 27);
    }

    private void drawLinearGridX(Graphics2D g, double min, double max) {
        double step = niceStep((max - min) / 8);
        List<AxisTick> ticks = new ArrayList<>();
        for (long i = (long) Math.ceil(min / step); i * step <= max; i++) {
            double value = i * step;
            int x = plotLeft + (int) Math.round((value - min) / (max - min) * plotWidth());
            gridLine(g, x, TOP, x, plotBottom(), GRID);
            ticks.add(new AxisTick(x, number(value), true));
        }
        drawTickLabels(g, ticks, true);
    }

    private void drawLineLegend(Graphics2D g, List<LineSeries> series, List<Color> colors, int rows) {
        gridLine(g, plotLeft, chartHeight + 3, WIDTH - RIGHT, chartHeight + 3, GRID);
        g.setFont(ChartFonts.at(16));
        g.setColor(MUTED);
        g.drawString("SERIES", plotLeft, chartHeight + 31);
        int columnWidth = (plotWidth() - 32) / 2;
        for (int i = 0; i < series.size(); i++) {
            int x = plotLeft + i / rows * (columnWidth + 32);
            int y = chartHeight + 65 + i % rows * 33;
            g.setColor(colors.get(i));
            g.setStroke(new BasicStroke(2.5f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
            g.drawLine(x, y - 6, x + 28, y - 6);
            g.setFont(ChartFonts.at(18));
            g.setColor(TEXT);
            g.drawString(series.get(i).name(), x + 44, y);
        }
    }

    /**
     * Writes an 1800x1200 PNG. Values in {@code histogram} are interpreted in {@code unit}.
     * An empty histogram or one containing zero latencies cannot be plotted on log axes.
     */
    public static void writePng(Histogram histogram, LatencyUnit unit, ChartType type,
                                Path output, String title) throws IOException {
        writePng(histogram, unit, type, output, title, TextRendering.SMOOTH);
    }

    /** Writes a PNG with the selected text rasterization mode and embedded IBM Plex Sans SemiBold. */
    public static void writePng(Histogram histogram, LatencyUnit unit, ChartType type,
                                Path output, String title, TextRendering textRendering) throws IOException {
        writePng(histogram, unit, type, output, title, textRendering, DistributionScale.LINEAR);
    }

    /** Writes a PNG; the distribution scale option does not affect percentile charts. */
    public static void writePng(Histogram histogram, LatencyUnit unit, ChartType type,
                                Path output, String title, TextRendering textRendering,
                                DistributionScale distributionScale) throws IOException {
        writePng(histogram, unit, type, output, title, textRendering, distributionScale, PercentileRange.BALANCED);
    }

    /** Writes a PNG with a balanced, logarithmic full, or logarithmic tail percentile axis. */
    public static void writePng(Histogram histogram, LatencyUnit unit, ChartType type,
                                Path output, String title, TextRendering textRendering,
                                DistributionScale distributionScale, PercentileRange percentileRange) throws IOException {
        writePng(histogram, unit, type, output, title, textRendering, distributionScale,
                percentileRange, DistributionStyle.HISTOGRAM);
    }

    /** Writes a PNG with the selected distribution rendering style. */
    public static void writePng(Histogram histogram, LatencyUnit unit, ChartType type,
                                Path output, String title, TextRendering textRendering,
                                DistributionScale distributionScale, PercentileRange percentileRange,
                                DistributionStyle distributionStyle) throws IOException {
        Objects.requireNonNull(histogram, "histogram");
        Objects.requireNonNull(unit, "unit");
        Objects.requireNonNull(type, "type");
        Objects.requireNonNull(output, "output");
        Objects.requireNonNull(textRendering, "textRendering");
        Objects.requireNonNull(distributionScale, "distributionScale");
        Objects.requireNonNull(percentileRange, "percentileRange");
        Objects.requireNonNull(distributionStyle, "distributionStyle");
        validateHistogram(histogram);
        boolean ridgeline = type == ChartType.DISTRIBUTION && distributionStyle == DistributionStyle.RIDGELINE;
        LatencyCharts renderer = new LatencyCharts(HEIGHT, ridgeline ? RIDGE_LEFT : LEFT);
        int sampling = textRendering == TextRendering.SHARP ? 1 : SUPERSAMPLING;
        BufferedImage image = new BufferedImage(WIDTH * sampling, HEIGHT * sampling, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = image.createGraphics();
        try {
            g.scale(sampling, sampling);
            renderer.prepareGraphics(g, textRendering, HEIGHT);
            if (type == ChartType.DISTRIBUTION && distributionStyle != DistributionStyle.HISTOGRAM) {
                List<LatencySeries> single = List.of(new LatencySeries(
                        title == null || title.isBlank() ? "Latency" : title, histogram, unit));
                Bounds bounds = distributionBounds(single, distributionScale, true);
                String stats = appendClippedNote(singleStats(histogram, unit), bounds);
                if (distributionStyle == DistributionStyle.RIDGELINE) {
                    renderer.drawHeading(g, "LATENCY DENSITY (RIDGELINE)", title, stats);
                    renderer.drawRidgelineDistributions(g, single, List.of(ACCENT), distributionScale, bounds);
                } else {
                    renderer.drawHeading(g, "LATENCY DENSITY", title, stats);
                    renderer.drawDensityDistributions(g, single, List.of(ACCENT), new int[] { 0 },
                            distributionScale, bounds, false);
                }
            } else {
                renderer.drawHeader(g, histogram, unit, type, title);
                if (type == ChartType.DISTRIBUTION) {
                    renderer.drawDistribution(g, histogram, unit, distributionScale);
                } else {
                    renderer.drawPercentiles(g, histogram, unit, percentileRange);
                }
            }
        } finally {
            g.dispose();
        }
        savePng(image, output, sampling);
    }

    private static void validateHistogram(Histogram histogram) {
        if (histogram.getTotalCount() == 0 || histogram.getMinValue() <= 0) {
            throw new IllegalArgumentException("Histogram must contain positive latency samples");
        }
    }

    private void prepareGraphics(Graphics2D g, TextRendering textRendering, int height) {
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g.setRenderingHint(RenderingHints.KEY_STROKE_CONTROL, RenderingHints.VALUE_STROKE_PURE);
        g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, textRendering == TextRendering.SMOOTH
                ? RenderingHints.VALUE_TEXT_ANTIALIAS_ON : RenderingHints.VALUE_TEXT_ANTIALIAS_OFF);
        g.setRenderingHint(RenderingHints.KEY_FRACTIONALMETRICS, RenderingHints.VALUE_FRACTIONALMETRICS_OFF);
        g.setColor(BACKGROUND);
        g.fillRect(0, 0, WIDTH, height);
        g.setColor(PLOT);
        g.fillRoundRect(plotLeft, TOP, plotWidth(), plotHeight(), 12, 12);
    }

    private static void savePng(BufferedImage image, Path output, int sampling) throws IOException {
        if (sampling > 1) {
            BufferedImage downsampled = new BufferedImage(WIDTH, HEIGHT, BufferedImage.TYPE_INT_RGB);
            Graphics2D resize = downsampled.createGraphics();
            try {
                resize.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC);
                resize.drawImage(image, 0, 0, WIDTH, HEIGHT, null);
            } finally {
                resize.dispose();
            }
            image = downsampled;
        }
        Path absolute = output.toAbsolutePath();
        if (absolute.getParent() != null) {
            Files.createDirectories(absolute.getParent());
        }
        if (!ImageIO.write(image, "png", absolute.toFile())) {
            throw new IOException("PNG writer unavailable");
        }
    }

    private void drawHeader(Graphics2D g, Histogram h, LatencyUnit unit, ChartType type, String title) {
        drawHeading(g, type, title, singleStats(h, unit));
    }

    private static String singleStats(Histogram h, LatencyUnit unit) {
        return String.format(Locale.ROOT, "%,d samples     p50  %s     p99  %s     max  %s",
                h.getTotalCount(), time(unit.toPicoseconds(h.getValueAtPercentile(50))),
                time(unit.toPicoseconds(h.getValueAtPercentile(99))),
                time(unit.toPicoseconds(h.getMaxValue())));
    }

    private static String appendClippedNote(String stats, Bounds bounds) {
        return bounds.clipped() ? stats + "     x-axis clipped at " + time(bounds.maxPs()) + " (p99.8)" : stats;
    }

    private void drawHeading(Graphics2D g, ChartType type, String title, String stats) {
        drawHeading(g, type == ChartType.DISTRIBUTION ? "LATENCY DISTRIBUTION" : "LATENCY PERCENTILES", title, stats);
    }

    private void drawHeading(Graphics2D g, String kind, String title, String stats) {
        int x = headerLeft();
        int maxTitleWidth = WIDTH - RIGHT - x;
        g.setColor(TEXT);
        String heading = (title == null || title.isBlank()) ? "Latency" : title;
        int fontSize = 32;
        do {
            g.setFont(ChartFonts.at(fontSize--));
        } while (g.getFontMetrics().stringWidth(heading) > maxTitleWidth && fontSize >= 20);
        if (g.getFontMetrics().stringWidth(heading) > maxTitleWidth) {
            while (!heading.isEmpty() && g.getFontMetrics().stringWidth(heading + "…") > maxTitleWidth) {
                heading = heading.substring(0, heading.length() - 1);
            }
            heading += "…";
        }
        g.drawString(heading, x, 64);
        g.setColor(MUTED);
        g.setFont(ChartFonts.at(20));
        g.drawString(kind, x, 99);
        g.setFont(ChartFonts.at(18));
        g.drawString(stats, x, 137);
    }

    private void drawDistribution(Graphics2D g, Histogram h, LatencyUnit unit, DistributionScale scale) {
        drawDistributions(g, List.of(new LatencySeries("Latency", h, unit)),
                List.of(new Color(54, 174, 202)), new int[] { 0 }, scale, false);
    }

    private void drawDistributions(Graphics2D g, List<LatencySeries> series, List<Color> colors,
                                          int[] lineStyles, DistributionScale scale, boolean comparison) {
        boolean logarithmic = scale == DistributionScale.LOGARITHMIC;
        double min = Double.POSITIVE_INFINITY;
        double max = 0;
        for (LatencySeries item : series) {
            min = Math.min(min, item.unit().toPicoseconds(item.histogram().getMinValue()));
            max = Math.max(max, item.unit().toPicoseconds(item.histogram().getMaxValue()));
        }
        double[] bounds = logarithmic ? paddedBounds(min, max) : linearBounds(min, max);
        int bins = DistributionBins.binCount(series, bounds[0], bounds[1], scale, comparison ? 512 : 360);
        long[][] counts = new long[series.size()][];
        long peak = 1;
        for (int i = 0; i < series.size(); i++) {
            counts[i] = DistributionBins.counts(series.get(i), bounds[0], bounds[1], bins, scale);
            for (long count : counts[i]) peak = Math.max(peak, count);
        }
        double yMax;
        if (logarithmic) {
            yMax = Math.max(10, Math.pow(10, Math.ceil(Math.log10(peak))));
            drawTimeGridX(g, bounds[0], bounds[1]);
            drawCountGridY(g, yMax);
        } else {
            double step = Math.max(1, niceStep(peak / 5.0));
            yMax = Math.ceil(peak * 1.05 / step) * step;
            drawLinearTimeGridX(g, bounds[0], bounds[1]);
            drawLinearCountGridY(g, yMax, step);
        }
        for (int s = 0; s < series.size(); s++) {
            if (comparison) {
                drawDistributionOutline(g, counts[s], yMax, logarithmic, colors.get(s), lineStyles[s]);
            } else {
                g.setColor(colors.get(s));
                for (int i = 0; i < bins; i++) {
                    if (counts[s][i] == 0) continue;
                    int x1 = plotLeft + (int) Math.round(i * plotWidth() / (double) bins);
                    int x2 = plotLeft + (int) Math.round((i + 1) * plotWidth() / (double) bins);
                    int y = logarithmic ? countY(counts[s][i], yMax) : linearCountY(counts[s][i], yMax);
                    g.fillRect(x1, y, Math.max(1, x2 - x1), plotBottom() - y);
                }
            }
        }
        axisLabels(g, logarithmic ? "Latency (log scale)" : "Latency",
                logarithmic ? "Samples per logarithmic bin (log scale)" : "Samples per bin");
    }

    private record Bounds(double minPs, double maxPs, boolean clipped) { }

    private static Bounds distributionBounds(List<LatencySeries> series, DistributionScale scale,
                                             boolean clipExtremeLinearTail) {
        double min = Double.POSITIVE_INFINITY;
        double max = 0;
        double tailMax = 0;
        for (LatencySeries item : series) {
            min = Math.min(min, item.unit().toPicoseconds(item.histogram().getMinValue()));
            max = Math.max(max, item.unit().toPicoseconds(item.histogram().getMaxValue()));
            tailMax = Math.max(tailMax, item.unit().toPicoseconds(item.histogram().getValueAtPercentile(99.8)));
        }
        if (scale == DistributionScale.LOGARITHMIC) {
            double[] b = paddedBounds(min, max);
            return new Bounds(b[0], b[1], false);
        }
        if (clipExtremeLinearTail && tailMax > min && max > tailMax * 1.6) {
            double[] b = linearBounds(min, tailMax);
            return new Bounds(b[0], b[1], true);
        }
        double[] b = linearBounds(min, max);
        return new Bounds(b[0], b[1], false);
    }

    private void drawDensityDistributions(Graphics2D g, List<LatencySeries> series, List<Color> colors,
                                          int[] lineStyles, DistributionScale scale, Bounds bounds,
                                          boolean comparison) {
        boolean logarithmic = scale == DistributionScale.LOGARITHMIC;
        int points = plotWidth();
        List<KernelDensity.Curve> curves = new ArrayList<>(series.size());
        double peak = 0;
        for (LatencySeries item : series) {
            KernelDensity.Curve curve = KernelDensity.evaluate(item, bounds.minPs(), bounds.maxPs(), points, scale);
            curves.add(curve);
            for (double d : curve.density()) peak = Math.max(peak, d);
        }
        if (peak <= 0) peak = 1;

        double yScale = 1.0;
        String yLabel;
        double yMin;
        double yMax;
        if (logarithmic) {
            drawTimeGridX(g, bounds.minPs(), bounds.maxPs());
            yMax = niceLogCeiling(peak * 1.12);
            yMin = niceLogFloor(yMax / 10_000.0);
            drawDensityLogGridY(g, yMin, yMax);
            yLabel = "Probability density per decade (log scale)";
        } else {
            drawLinearTimeGridX(g, bounds.minPs(), bounds.maxPs());
            double span = bounds.maxPs() - bounds.minPs();
            double unitPs = densityUnitPicoseconds(span);
            String unitSuffix = densityUnitSuffix(unitPs);
            yScale = 100.0 * unitPs;
            double peakPct = peak * yScale;
            double step = niceStep(peakPct * 1.08 / 5.0);
            yMax = Math.ceil(peakPct * 1.08 / step) * step;
            yMin = 0;
            drawDensityLinearGridY(g, yMax, step);
            yLabel = "Density (% per " + unitSuffix + ")";
        }

        Shape oldClip = g.getClip();
        g.setClip(plotLeft, TOP, plotWidth(), plotHeight());
        try {
            for (int s = 0; s < series.size(); s++) {
                double[] d = curves.get(s).density();
                Color color = colors.get(s);
                Path2D.Double fill = new Path2D.Double();
                Path2D.Double stroke = new Path2D.Double();
                double minY = plotBottom();
                boolean penDown = false;
                fill.moveTo(plotLeft, plotBottom());
                for (int i = 0; i < points; i++) {
                    double x = plotLeft + i * plotWidth() / (double) (points - 1);
                    double val = d[i] * yScale;
                    double py = logarithmic
                            ? densityLogY(val, yMin, yMax)
                            : plotBottom() - Math.min(1.05, Math.max(0, val / yMax)) * plotHeight();
                    double clampedFillY = Math.min(plotBottom(), Math.max(TOP, py));
                    fill.lineTo(x, clampedFillY);
                    minY = Math.min(minY, clampedFillY);
                    boolean visible = !logarithmic || val >= yMin * 0.85;
                    if (visible) {
                        double strokeY = Math.max(TOP, Math.min(plotBottom(), py));
                        if (!penDown) {
                            stroke.moveTo(x, strokeY);
                            penDown = true;
                        } else {
                            stroke.lineTo(x, strokeY);
                        }
                    } else {
                        penDown = false;
                    }
                }
                fill.lineTo(plotLeft + plotWidth(), plotBottom());
                fill.closePath();

                int topAlpha = comparison ? 42 : 76;
                int botAlpha = comparison ? 4 : 8;
                g.setPaint(new GradientPaint(0, (float) minY, new Color(color.getRed(), color.getGreen(), color.getBlue(), topAlpha),
                        0, plotBottom(), new Color(color.getRed(), color.getGreen(), color.getBlue(), botAlpha)));
                g.fill(fill);

                g.setColor(color);
                g.setStroke(seriesStroke(lineStyles[s], comparison ? 1.85f : 2.4f));
                g.draw(stroke);

                drawPercentileMarkerOnDensity(g, series.get(s), d, yScale, yMin, yMax, bounds, logarithmic, color);
            }
        } finally {
            g.setClip(oldClip);
        }
        axisLabels(g, logarithmic ? "Latency (log scale)" : "Latency", yLabel);
    }

    private void drawPercentileMarkerOnDensity(Graphics2D g, LatencySeries item, double[] density,
                                               double yScale, double yMin, double yMax,
                                               Bounds bounds, boolean logarithmic, Color color) {
        double p50Ps = item.unit().toPicoseconds(item.histogram().getValueAtPercentile(50));
        if (p50Ps < bounds.minPs() || p50Ps > bounds.maxPs()) return;
        double frac = xFraction(p50Ps, bounds.minPs(), bounds.maxPs(), logarithmic);
        int idx = Math.max(0, Math.min(density.length - 1, (int) Math.round(frac * (density.length - 1))));
        double val = density[idx] * yScale;
        if (logarithmic && val < yMin) return;
        double py = logarithmic
                ? densityLogY(val, yMin, yMax)
                : plotBottom() - Math.min(1.0, Math.max(0, val / yMax)) * plotHeight();
        double px = plotLeft + frac * plotWidth();
        int ix = (int) Math.round(px);
        int iy = (int) Math.round(Math.max(TOP + 4, Math.min(plotBottom() - 4, py)));
        g.setColor(PLOT);
        g.fillOval(ix - 5, iy - 5, 10, 10);
        g.setColor(color);
        g.fillOval(ix - 3, iy - 3, 6, 6);
    }

    private void drawRidgelineDistributions(Graphics2D g, List<LatencySeries> series, List<Color> colors,
                                            DistributionScale scale, Bounds bounds) {
        boolean logarithmic = scale == DistributionScale.LOGARITHMIC;
        if (logarithmic) {
            drawTimeGridX(g, bounds.minPs(), bounds.maxPs());
        } else {
            drawLinearTimeGridX(g, bounds.minPs(), bounds.maxPs());
        }

        int n = series.size();
        int points = plotWidth();
        double topPad = 16.0;
        double bottomPad = 12.0;
        double usable = plotHeight() - topPad - bottomPad;
        double overlap = n <= 2 ? 0.92 : 1.35;
        double laneStep = n == 1 ? usable : usable / (n - 1 + overlap);
        double ridgeHeight = n == 1 ? usable * 0.85 : laneStep * overlap;

        List<KernelDensity.Curve> curves = new ArrayList<>(n);
        for (LatencySeries item : series) {
            curves.add(KernelDensity.evaluate(item, bounds.minPs(), bounds.maxPs(), points, scale));
        }

        Shape oldClip = g.getClip();
        for (int i = 0; i < n; i++) {
            double baselineY = n == 1
                    ? plotBottom() - bottomPad
                    : TOP + topPad + ridgeHeight + i * laneStep;
            double[] d = curves.get(i).density();
            double seriesPeak = 0;
            for (double v : d) seriesPeak = Math.max(seriesPeak, v);
            if (seriesPeak <= 0) seriesPeak = 1;

            Color color = colors.get(i);
            Path2D.Double fill = new Path2D.Double();
            Path2D.Double stroke = new Path2D.Double();
            fill.moveTo(plotLeft, baselineY);
            for (int k = 0; k < points; k++) {
                double x = plotLeft + k * plotWidth() / (double) (points - 1);
                double y = baselineY - (d[k] / seriesPeak) * ridgeHeight;
                fill.lineTo(x, y);
                if (k == 0) stroke.moveTo(x, y);
                else stroke.lineTo(x, y);
            }
            fill.lineTo(plotLeft + plotWidth(), baselineY);
            fill.closePath();

            g.setClip(plotLeft, TOP, plotWidth(), plotHeight());
            try {
                g.setColor(PLOT);
                g.fill(fill);
                g.setPaint(new GradientPaint(0, (float) (baselineY - ridgeHeight),
                        new Color(color.getRed(), color.getGreen(), color.getBlue(), 105),
                        0, (float) baselineY,
                        new Color(color.getRed(), color.getGreen(), color.getBlue(), 16)));
                g.fill(fill);

                gridLine(g, plotLeft, (int) Math.round(baselineY), WIDTH - RIGHT, (int) Math.round(baselineY), GRID);

                drawRidgePercentileTick(g, series.get(i), 50, d, seriesPeak, baselineY, ridgeHeight, bounds, logarithmic, color, true);
                drawRidgePercentileTick(g, series.get(i), 99, d, seriesPeak, baselineY, ridgeHeight, bounds, logarithmic, color, false);

                g.setColor(color);
                g.setStroke(new BasicStroke(2.0f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
                g.draw(stroke);
            } finally {
                g.setClip(oldClip);
            }

            drawRidgeLaneLabel(g, series.get(i), color, baselineY, laneStep);
        }
        axisLabels(g, logarithmic ? "Latency (log scale)" : "Latency", "");
    }

    private void drawRidgePercentileTick(Graphics2D g, LatencySeries item, double percentile, double[] density,
                                         double seriesPeak, double baselineY, double ridgeHeight,
                                         Bounds bounds, boolean logarithmic, Color color, boolean median) {
        double ps = item.unit().toPicoseconds(item.histogram().getValueAtPercentile(percentile));
        if (ps < bounds.minPs() || ps > bounds.maxPs()) return;
        double frac = xFraction(ps, bounds.minPs(), bounds.maxPs(), logarithmic);
        int idx = Math.max(0, Math.min(density.length - 1, (int) Math.round(frac * (density.length - 1))));
        double curveY = baselineY - (density[idx] / seriesPeak) * ridgeHeight;
        int ix = plotLeft + (int) Math.round(frac * plotWidth());
        g.setColor(new Color(color.getRed(), color.getGreen(), color.getBlue(), median ? 150 : 95));
        g.setStroke(median
                ? new BasicStroke(1.25f)
                : new BasicStroke(1.0f, BasicStroke.CAP_BUTT, BasicStroke.JOIN_BEVEL, 10, new float[] { 4, 4 }, 0));
        g.drawLine(ix, (int) Math.round(curveY), ix, (int) Math.round(baselineY));
        if (median) {
            g.setColor(color);
            g.fillOval(ix - 3, (int) Math.round(curveY) - 3, 6, 6);
        }
    }

    private void drawRidgeLaneLabel(Graphics2D g, LatencySeries item, Color color,
                                    double baselineY, double laneStep) {
        int leftEdge = 54;
        int maxTextWidth = plotLeft - leftEdge - 22;
        boolean compact = laneStep < 62;
        int nameSize = compact ? 14 : 16;
        int statsSize = compact ? 12 : 13;
        int base = (int) Math.round(baselineY);
        int nameY = compact ? base - 12 : base - 18;
        int statsY = compact ? base + 4 : base + 2;

        g.setColor(color);
        g.setStroke(new BasicStroke(2.5f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
        g.drawLine(leftEdge, nameY - 5, leftEdge + 16, nameY - 5);

        g.setFont(ChartFonts.at(nameSize));
        FontMetrics fm = g.getFontMetrics();
        String name = item.name();
        int available = maxTextWidth - 26;
        if (fm.stringWidth(name) > available) {
            while (!name.isEmpty() && fm.stringWidth(name + "…") > available) {
                name = name.substring(0, name.length() - 1);
            }
            name += "…";
        }
        g.setColor(TEXT);
        g.drawString(name, leftEdge + 24, nameY);

        String stats = String.format(Locale.ROOT, "p50 %s   p99 %s   (%,d)",
                time(item.unit().toPicoseconds(item.histogram().getValueAtPercentile(50))),
                time(item.unit().toPicoseconds(item.histogram().getValueAtPercentile(99))),
                item.histogram().getTotalCount());
        g.setFont(ChartFonts.at(statsSize));
        g.setColor(MUTED);
        g.drawString(stats, leftEdge + 24, statsY);
    }

    private void drawDensityLogGridY(Graphics2D g, double yMin, double yMax) {
        List<AxisTick> ticks = new ArrayList<>();
        double startDecade = Math.pow(10, Math.floor(Math.log10(yMin)));
        for (double decade = startDecade; decade <= yMax * 1.0001; decade *= 10.0) {
            for (int factor = 1; factor < 10; factor++) {
                double value = decade * factor;
                if (value < yMin * 0.9999 || value > yMax * 1.0001) continue;
                int y = (int) Math.round(densityLogY(value, yMin, yMax));
                boolean major = factor == 1 || Math.abs(value - yMax) / yMax < 1e-4;
                gridLine(g, plotLeft, y, WIDTH - RIGHT, y, major ? GRID : SUBGRID);
                if (major) {
                    ticks.add(new AxisTick(y, formatDensityTick(value), true));
                }
            }
        }
        drawTickLabels(g, ticks, false);
    }

    private static double niceLogCeiling(double value) {
        double decade = Math.pow(10, Math.floor(Math.log10(value)));
        double norm = value / decade;
        if (norm <= 1.0) return decade;
        if (norm <= 2.0) return 2.0 * decade;
        if (norm <= 5.0) return 5.0 * decade;
        return 10.0 * decade;
    }

    private static double niceLogFloor(double value) {
        return Math.pow(10, Math.floor(Math.log10(value)));
    }

    private void drawDensityLinearGridY(Graphics2D g, double max, double step) {
        int subdivisions = (int) Math.round(max / step * 5);
        List<AxisTick> ticks = new ArrayList<>();
        for (int i = 0; i <= subdivisions; i++) {
            double value = i * step / 5.0;
            int y = linearCountY(value, max);
            boolean major = i % 5 == 0;
            gridLine(g, plotLeft, y, WIDTH - RIGHT, y, major ? GRID : FINE_GRID);
            if (major) {
                ticks.add(new AxisTick(y, formatDensityTick(value) + "%", true));
            }
        }
        drawTickLabels(g, ticks, false);
    }

    private double densityLogY(double value, double yMin, double yMax) {
        double clamped = Math.max(yMin * 0.5, value);
        return plotBottom() - (Math.log10(clamped) - Math.log10(yMin))
                / (Math.log10(yMax) - Math.log10(yMin)) * plotHeight();
    }

    private static double xFraction(double ps, double minPs, double maxPs, boolean logarithmic) {
        if (logarithmic) {
            return (Math.log10(ps) - Math.log10(minPs)) / (Math.log10(maxPs) - Math.log10(minPs));
        }
        return (ps - minPs) / (maxPs - minPs);
    }

    private static double densityUnitPicoseconds(double spanPs) {
        if (spanPs < 1_000) return 1.0;
        if (spanPs < 1_000_000) return 1_000.0;
        if (spanPs < 1_000_000_000) return 1_000_000.0;
        if (spanPs < 1_000_000_000_000.0) return 1_000_000_000.0;
        return 1_000_000_000_000.0;
    }

    private static String densityUnitSuffix(double unitPs) {
        if (unitPs <= 1.0) return "ps";
        if (unitPs <= 1_000.0) return "ns";
        if (unitPs <= 1_000_000.0) return "us";
        if (unitPs <= 1_000_000_000.0) return "ms";
        return "s";
    }

    private static String formatDensityTick(double value) {
        if (value == 0) return "0";
        if (value >= 1) return number(value);
        int decimals = Math.max(1, (int) Math.ceil(-Math.log10(value)) + 1);
        return String.format(Locale.ROOT, "%1$." + decimals + "f", value)
                .replaceFirst("0+$", "").replaceFirst("\\.$", "");
    }

    private void drawDistributionOutline(Graphics2D g, long[] counts, double max,
                                                  boolean logarithmic, Color color, int lineStyle) {
        Path2D.Double outline = new Path2D.Double();
        for (int i = 0; i < counts.length; i++) {
            if (counts[i] == 0) continue;
            double x1 = plotLeft + i * plotWidth() / (double) counts.length;
            double x2 = plotLeft + (i + 1) * plotWidth() / (double) counts.length;
            double y = logarithmic ? countYPosition(counts[i], max)
                    : plotBottom() - counts[i] / max * plotHeight();
            if (i == 0 || counts[i - 1] == 0) outline.moveTo(x1, plotBottom());
            outline.lineTo(x1, y);
            outline.lineTo(x2, y);
            if (i + 1 == counts.length || counts[i + 1] == 0) {
                outline.lineTo(x2, plotBottom());
                outline.closePath();
            }
        }
        g.setColor(new Color(color.getRed(), color.getGreen(), color.getBlue(), 14));
        g.fill(outline);
        g.setColor(color);
        g.setStroke(seriesStroke(lineStyle));
        g.draw(outline);
    }

    private void drawLinearTimeGridX(Graphics2D g, double min, double max) {
        double step = niceStep((max - min) / 7);
        double minorStep = step / 5;
        long first = (long) Math.ceil(min / minorStep);
        long last = (long) Math.floor(max / minorStep);
        List<AxisTick> ticks = new ArrayList<>();
        for (long i = first; i <= last; i++) {
            double value = i * minorStep;
            int x = plotLeft + (int) Math.round((value - min) / (max - min) * plotWidth());
            boolean major = i % 5 == 0;
            gridLine(g, x, TOP, x, plotBottom(), major ? GRID : FINE_GRID);
            ticks.add(new AxisTick(x, time(value), major));
        }
        drawTickLabels(g, ticks, true);
    }

    private void drawLinearCountGridY(Graphics2D g, double max, double step) {
        int subdivisions = (int) Math.round(max / step * 5);
        List<AxisTick> ticks = new ArrayList<>();
        for (int i = 0; i <= subdivisions; i++) {
            double value = i * step / 5;
            int y = linearCountY(value, max);
            boolean major = i % 5 == 0;
            gridLine(g, plotLeft, y, WIDTH - RIGHT, y, major ? GRID : FINE_GRID);
            if (value == Math.rint(value)) ticks.add(new AxisTick(y, String.format(Locale.ROOT, "%.0f", value), major));
        }
        drawTickLabels(g, ticks, false);
    }

    private int linearCountY(double value, double max) {
        return plotBottom() - (int) Math.round(value / max * plotHeight());
    }

    private static double niceStep(double target) {
        double base = Math.pow(10, Math.floor(Math.log10(target)));
        double factor = target / base;
        return base * (factor <= 1 ? 1 : factor <= 2 ? 2 : factor <= 5 ? 5 : 10);
    }

    private static double[] linearBounds(double min, double max) {
        double span = Math.max(max - min, min * 0.0001);
        return new double[] { Math.max(0, min - span * 0.125), max + span * 0.125 };
    }

    private static List<Color> seriesColors(int count) {
        Random random = new Random(0x434841525453L);
        List<Color> colors = new ArrayList<>();
        float offset = random.nextFloat();
        for (int i = 0; i < count; i++) {
            float hue = (offset + i / (float) count) % 1;
            colors.add(Color.getHSBColor(hue, 0.62f + random.nextFloat() * 0.15f,
                    0.94f + random.nextFloat() * 0.06f));
        }
        Collections.shuffle(colors, random);
        return colors;
    }

    private static int[] seriesLineStyles(List<LatencySeries> series) {
        int[] styles = new int[series.size()];
        for (int i = 0; i < series.size(); i++) {
            for (int j = 0; j < i; j++) {
                if (nearbyPercentiles(series.get(i), series.get(j), 50)
                        && nearbyPercentiles(series.get(i), series.get(j), 99)) {
                    styles[i] = Math.max(styles[i], styles[j] + 1);
                }
            }
        }
        return styles;
    }

    private static boolean nearbyPercentiles(LatencySeries first, LatencySeries second, double percentile) {
        double a = first.unit().toPicoseconds(first.histogram().getValueAtPercentile(percentile));
        double b = second.unit().toPicoseconds(second.histogram().getValueAtPercentile(percentile));
        return Math.max(a, b) / Math.min(a, b) <= 1.03;
    }

    private static BasicStroke seriesStroke(int style) {
        return seriesStroke(style, 1.25f);
    }

    private static BasicStroke seriesStroke(int style, float width) {
        if (style == 0) return new BasicStroke(width, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND);
        float[] dash = switch (style % 3) {
            case 1 -> new float[] { 10, 7 };
            case 2 -> new float[] { 3, 6 };
            default -> new float[] { 13, 5, 3, 5 };
        };
        return new BasicStroke(width, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND, 10, dash, style / 3 * 2f);
    }

    private record LegendLayout(List<List<String>> labels, int rows, int rowHeight, int height) { }

    private static LegendLayout legendLayout(FontMetrics metrics, List<LatencySeries> series) {
        int width = (WIDTH - LEFT - RIGHT - 32) / 2 - 44;
        int lines = 1;
        List<List<String>> labels = new ArrayList<>();
        for (LatencySeries item : series) {
            List<String> label = wrapLegendName(metrics, item.name(), width);
            labels.add(label);
            lines = Math.max(lines, label.size());
        }
        int rows = (series.size() + 1) / 2;
        int rowHeight = lines * 21 + 33;
        return new LegendLayout(labels, rows, rowHeight, 72 + rows * rowHeight);
    }

    private static List<String> wrapLegendName(FontMetrics metrics, String name, int width) {
        List<String> lines = new ArrayList<>();
        while (metrics.stringWidth(name) > width) {
            int end = name.length();
            while (end > 1 && metrics.stringWidth(name.substring(0, end)) > width) end--;
            int boundary = Math.max(name.lastIndexOf('-', end - 1), name.lastIndexOf(' ', end - 1)) + 1;
            if (boundary >= end / 2) end = boundary;
            lines.add(name.substring(0, end).trim());
            name = name.substring(end).trim();
        }
        lines.add(name);
        return lines;
    }

    private void drawLegend(Graphics2D g, List<LatencySeries> series, List<Color> colors,
                                   int[] lineStyles, LegendLayout layout) {
        gridLine(g, plotLeft, chartHeight + 3, WIDTH - RIGHT, chartHeight + 3, GRID);
        g.setFont(ChartFonts.at(16));
        g.setColor(MUTED);
        g.drawString("MEASUREMENTS", plotLeft, chartHeight + 31);
        int columnWidth = (plotWidth() - 32) / 2;
        for (int i = 0; i < series.size(); i++) {
            int column = i / layout.rows();
            int row = i % layout.rows();
            int x = plotLeft + column * (columnWidth + 32);
            int y = chartHeight + 65 + row * layout.rowHeight();
            g.setColor(colors.get(i));
            g.setStroke(seriesStroke(lineStyles[i]));
            g.drawLine(x, y - 6, x + 28, y - 6);
            g.setFont(ChartFonts.at(16));
            g.setColor(TEXT);
            for (String line : layout.labels().get(i)) {
                g.drawString(line, x + 44, y);
                y += 21;
            }
            LatencySeries item = series.get(i);
            String stats = String.format(Locale.ROOT, "%,d samples     p50 %s     p99 %s",
                    item.histogram().getTotalCount(),
                    time(item.unit().toPicoseconds(item.histogram().getValueAtPercentile(50))),
                    time(item.unit().toPicoseconds(item.histogram().getValueAtPercentile(99))));
            g.setFont(ChartFonts.at(14));
            g.setColor(MUTED);
            g.drawString(stats, x + 44, y + 1);
        }
    }

    private void drawPercentiles(Graphics2D g, Histogram h, LatencyUnit unit, PercentileRange range) {
        drawPercentileSeries(g, List.of(new LatencySeries("Latency", h, unit)), List.of(ACCENT),
                new int[] { 0 }, range, false);
    }

    private void drawPercentileSeries(Graphics2D g, List<LatencySeries> series, List<Color> colors,
                                              int[] lineStyles, PercentileRange range, boolean comparison) {
        List<InterpolatedPercentiles> curves = new ArrayList<>();
        double min = Double.POSITIVE_INFINITY;
        double max = 0;
        double oddsMax = 100_000;
        for (LatencySeries item : series) {
            InterpolatedPercentiles percentiles = new InterpolatedPercentiles(item.histogram(), item.unit());
            curves.add(percentiles);
            min = Math.min(min, percentiles.valueAt(range.start));
            max = Math.max(max, percentiles.valueAt(100));
            oddsMax = Math.max(oddsMax, item.histogram().getTotalCount());
        }
        double[] bounds = fittedBounds(min, max);
        PercentileAxis axis = new PercentileAxis(range, oddsMax);
        drawPercentileGridX(g, axis);
        drawTimeGridY(g, bounds[0], bounds[1]);
        for (int s = 0; s < series.size(); s++) {
            g.setColor(colors.get(s));
            g.setStroke(seriesStroke(lineStyles[s], comparison ? 1.25f : 2f));
            Path2D.Double curve = new Path2D.Double();
            int points = plotWidth() * SUPERSAMPLING;
            for (int i = 0; i <= points; i++) {
                double percentile = axis.percentileAt(i / (double) points);
                double latency = curves.get(s).valueAt(percentile);
                double y = timeYPosition(latency, bounds[0], bounds[1]);
                double x = plotLeft + i / (double) SUPERSAMPLING;
                if (i == 0) curve.moveTo(x, y);
                else curve.lineTo(x, y);
            }
            g.draw(curve);
        }
        axisLabels(g, range == PercentileRange.BALANCED
                ? "Percentile (linear 0–50%; logarithmic tail)"
                : "Percentile (log distance to 100%)", "Latency (log scale)");
    }

    private void drawTimeGridX(Graphics2D g, double min, double max) {
        List<AxisTick> ticks = new ArrayList<>();
        for (int exponent = (int) Math.floor(Math.log10(min)); exponent <= Math.ceil(Math.log10(max)); exponent++) {
            double base = Math.pow(10, exponent);
            for (int tenth = 10; tenth < 100; tenth++) {
                double value = base * tenth / 10;
                if (value < min || value > max) continue;
                int x = timeX(value, min, max);
                boolean marked = tenth % 10 == 0;
                if (!marked && timeX(value + base / 10, min, max) - x < 18) continue;
                gridLine(g, x, TOP, x, plotBottom(), tenth == 10 ? GRID : marked ? SUBGRID : FINE_GRID);
                ticks.add(new AxisTick(x, time(value), marked));
            }
        }
        drawTickLabels(g, ticks, true);
    }

    private void drawCountGridY(Graphics2D g, double max) {
        List<AxisTick> ticks = new ArrayList<>();
        for (double decade = 1; decade <= max; decade *= 10) {
            for (int factor = 1; factor < 10; factor++) {
                double value = decade * factor;
                if (value > max) break;
                int y = countY(value, max);
                gridLine(g, plotLeft, y, WIDTH - RIGHT, y, factor == 1 ? GRID : SUBGRID);
                ticks.add(new AxisTick(y, String.format(Locale.ROOT, "%.0f", value), factor == 1));
            }
        }
        drawTickLabels(g, ticks, false);
    }

    private void drawTimeGridY(Graphics2D g, double min, double max) {
        if (max / min < Math.sqrt(10)) {
            drawNarrowTimeGridY(g, min, max);
            return;
        }
        List<AxisTick> ticks = new ArrayList<>();
        for (int exponent = (int) Math.floor(Math.log10(min)); exponent <= Math.ceil(Math.log10(max)); exponent++) {
            double base = Math.pow(10, exponent);
            for (int hundredth = 100; hundredth < 1_000; hundredth++) {
                double value = base * hundredth / 100;
                if (value < min || value > max) continue;
                int y = timeY(value, min, max);
                boolean marked = hundredth % 100 == 0;
                boolean secondary = hundredth % 10 == 0;
                if (!marked && y - timeY(value + (secondary ? base / 10 : base / 100), min, max) < 18) continue;
                gridLine(g, plotLeft, y, WIDTH - RIGHT, y, secondary ? GRID : FINE_GRID);
                ticks.add(new AxisTick(y, time(value), secondary));
            }
        }
        drawTickLabels(g, ticks, false);
    }

    private void drawNarrowTimeGridY(Graphics2D g, double min, double max) {
        double step = niceStep((max - min) / 6);
        double minorStep = step / 5;
        long first = (long) Math.ceil(min / minorStep);
        long last = (long) Math.floor(max / minorStep);
        List<AxisTick> ticks = new ArrayList<>();
        for (long i = first; i <= last; i++) {
            double value = i * minorStep;
            int y = timeY(value, min, max);
            boolean major = i % 5 == 0;
            if (!major && y - timeY(value + minorStep, min, max) < 18) continue;
            gridLine(g, plotLeft, y, WIDTH - RIGHT, y, major ? GRID : FINE_GRID);
            ticks.add(new AxisTick(y, time(value), major));
        }
        drawTickLabels(g, ticks, false);
    }

    private void drawPercentileGridX(Graphics2D g, PercentileAxis axis) {
        double oddsMin = axis.oddsMin();
        double oddsMax = axis.oddsMax();
        List<AxisTick> ticks = new ArrayList<>();
        // Round tail probabilities (1, 2, ..., 9 times a power of ten),
        // rather than round inverse-tail values, keep the minor grid intuitive.
        for (double upperOdds = 1; upperOdds <= oddsMax * 10; upperOdds *= 10) {
            for (int factor = 1; factor < 10; factor++) {
                double odds = upperOdds / factor;
                if (odds < oddsMin || odds > oddsMax) continue;
                int x = percentileX(odds, axis);
                boolean major = odds == 2 || factor == 1;
                if (!major && x - percentileX(upperOdds / (factor + 1), axis) < 10) continue;
                gridLine(g, x, TOP, x, plotBottom(), major ? GRID : SUBGRID);
            }
        }
        if (oddsMin == 1) ticks.add(new AxisTick(plotLeft, "0%", true));
        int medianX = percentileX(2, axis);
        ticks.add(new AxisTick(medianX, "50%", true));
        for (double odds = 10; odds <= oddsMax * 1.000001; odds *= 10) {
            ticks.add(new AxisTick(percentileX(odds, axis), percentileLabel(odds), true));
        }
        for (double percentile : new double[] { 10, 20, 30, 40, 60, 70, 75, 80, 85 }) {
            double odds = 1 / (1 - percentile / 100);
            if (odds < oddsMin) continue;
            int x = percentileX(odds, axis);
            gridLine(g, x, TOP, x, plotBottom(), SUBGRID);
            ticks.add(new AxisTick(x, String.format(Locale.ROOT, "%.0f%%", percentile), false));
        }
        for (double decade = 10; decade < oddsMax; decade *= 10) {
            for (int factor : new int[] { 2, 5 }) {
                double odds = decade * factor;
                if (odds > oddsMax) continue;
                ticks.add(new AxisTick(percentileX(odds, axis), percentileLabel(odds), false));
            }
        }
        drawTickLabels(g, ticks, true);
    }

    private static String percentileLabel(double odds) {
        double p = 100 * (1 - 1 / odds);
        int decimals = Math.max(0, (int) Math.ceil(Math.log10(odds)) - 2);
        return String.format(Locale.ROOT, "%1$." + decimals + "f%%", p);
    }

    private static void gridLine(Graphics2D g, int x1, int y1, int x2, int y2, Color color) {
        g.setColor(color);
        g.setStroke(new BasicStroke(1f));
        g.drawLine(x1, y1, x2, y2);
    }

    private int timeX(double value, double min, double max) {
        return plotLeft + (int) Math.round((Math.log10(value) - Math.log10(min)) /
                (Math.log10(max) - Math.log10(min)) * plotWidth());
    }

    private int percentileX(double odds, PercentileAxis axis) {
        return plotLeft + (int) Math.round(axis.fractionAtOdds(odds) * plotWidth());
    }

    private record AxisTick(int pixel, String text, boolean major) { }

    private void drawTickLabels(Graphics2D g, List<AxisTick> ticks, boolean horizontal) {
        List<int[]> occupied = new ArrayList<>();
        for (boolean priority : new boolean[] { true, false }) {
            for (AxisTick tick : ticks) {
                if (tick.major() != priority) continue;
                g.setFont(ChartFonts.at(priority ? 18 : 16));
                FontMetrics metrics = g.getFontMetrics();
                int extent = horizontal ? metrics.stringWidth(tick.text()) : metrics.getHeight();
                int start = tick.pixel() - extent / 2;
                int end = start + extent;
                int gap = horizontal ? 10 : 8;
                boolean overlaps = false;
                for (int[] range : occupied) {
                    if (start < range[1] + gap && end > range[0] - gap) {
                        overlaps = true;
                        break;
                    }
                }
                if (overlaps) continue;
                occupied.add(new int[] { start, end });
                if (horizontal) labelX(g, tick.pixel(), tick.text(), priority);
                else labelY(g, tick.pixel(), tick.text(), priority);
            }
        }
    }

    private void labelX(Graphics2D g, int x, String text, boolean major) {
        g.setFont(ChartFonts.at(major ? 18 : 16));
        g.setColor(major ? TEXT : MUTED);
        FontMetrics metrics = g.getFontMetrics();
        g.drawString(text, x - metrics.stringWidth(text) / 2, plotBottom() + 30);
    }

    private void labelY(Graphics2D g, int y, String text, boolean major) {
        g.setFont(ChartFonts.at(major ? 18 : 16));
        g.setColor(major ? TEXT : MUTED);
        FontMetrics metrics = g.getFontMetrics();
        g.drawString(text, plotLeft - 16 - metrics.stringWidth(text), y + 6);
    }

    private void axisLabels(Graphics2D g, String x, String y) {
        g.setColor(TEXT);
        g.setFont(ChartFonts.at(20));
        FontMetrics metrics = g.getFontMetrics();
        g.drawString(x, plotLeft + (plotWidth() - metrics.stringWidth(x)) / 2, chartHeight - 33);
        if (!y.isEmpty()) {
            g.rotate(-Math.PI / 2);
            g.drawString(y, -(TOP + (plotHeight() + metrics.stringWidth(y)) / 2), 34);
            g.rotate(Math.PI / 2);
        }
    }

    private int countY(double value, double max) {
        return (int) Math.round(countYPosition(value, max));
    }

    private double countYPosition(double value, double max) {
        return plotBottom() - Math.log10(value) / Math.log10(max) * plotHeight();
    }

    private int timeY(double value, double min, double max) {
        return (int) Math.round(timeYPosition(value, min, max));
    }

    private double timeYPosition(double value, double min, double max) {
        return plotBottom() - (Math.log10(value) - Math.log10(min)) /
                (Math.log10(max) - Math.log10(min)) * plotHeight();
    }

    private static double[] paddedBounds(double min, double max) {
        double lower = min / 1.12;
        double upper = max * 1.12;
        if (upper / lower < 1.4) {
            double center = Math.sqrt(lower * upper);
            lower = center / Math.sqrt(1.4);
            upper = center * Math.sqrt(1.4);
        }
        return new double[] { lower, upper };
    }

    private static double[] fittedBounds(double min, double max) {
        double low = Math.log10(min);
        double high = Math.log10(max);
        if (high - low < 0.0001) {
            low -= 0.02;
            high += 0.02;
        }
        double padding = (high - low) * 0.125;
        return new double[] { Math.pow(10, low - padding), Math.pow(10, high + padding) };
    }

    private static String time(double ps) {
        if (ps < 1_000) return number(ps) + "ps";
        if (ps < 1_000_000) return number(ps / 1_000) + "ns";
        if (ps < 1_000_000_000) return number(ps / 1_000_000) + "us";
        if (ps < 1_000_000_000_000.0) return number(ps / 1_000_000_000) + "ms";
        return number(ps / 1_000_000_000_000.0) + "s";
    }

    private static String number(double value) {
        int decimals = value >= 100 ? 2 : 3;
        return String.format(Locale.ROOT, "%1$." + decimals + "f", value)
                .replaceFirst("0+$", "").replaceFirst("\\.$", "");
    }

    private int headerLeft() { return plotLeft > LEFT ? 54 : plotLeft; }
    private int plotWidth() { return WIDTH - plotLeft - RIGHT; }
    private int plotHeight() { return chartHeight - TOP - BOTTOM; }
    private int plotBottom() { return chartHeight - BOTTOM; }
}
