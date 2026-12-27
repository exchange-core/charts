# Charts (`exchange.core2:charts`)

Lightweight Java library and CLI for generating dark-themed PNG latency and benchmark charts from [HdrHistogram](https://github.com/HdrHistogram/HdrHistogram) and CSV data.

## Features

- **Distribution (`HISTOGRAM`)**: X is latency, Y is sample count per bin. Supports both linear and logarithmic scales (`DistributionScale.LINEAR` / `LOGARITHMIC`), with discrete-step-aware binning so quantized timer steps (e.g., 1 ns or 10 ns) do not create artificially empty alternating bins.
- **Density (`DistributionStyle.DENSITY`)**: smooth probability density curve computed with an adaptive kernel density estimator (KDE) directly from occupied HDR buckets. Suppresses timer-tick aliasing in the dense body while widening only in sparse tails so real modes and total probability mass are preserved; linear X automatically clips extreme isolated outliers beyond `p99.8` when needed.
- **Ridgeline (`DistributionStyle.RIDGELINE`)**: stacked horizontal density lanes (one lane per series) with clean overlap occlusion, per-lane `p50` / `p99` markers, and aligned statistics labels on the left for comparing 4+ series without overlapping curves.
- **Percentiles (`ChartType.PERCENTILES`)**: `PercentileRange.BALANCED` (default) maps `0–50%` linearly onto the first 20% of plot width followed by a logarithmic tail to `99.999%`; `FULL` and `TAIL` use a pure `1/(1-p)` logarithmic axis. Curves are linearly interpolated across cumulative HDR bucket boundaries, while headline `p50`/`p99` values come directly from `HdrHistogram`.
- **Line plots (`writeLinePng` / `--lines`)**: multi-series polylines over linear X with either linear Y or logarithmic time Y (e.g., latency vs offered load or capacity vs reader count).
- **Percentile gradient (`writeGradientPng` / `--gradient`)**: one bar per offered load on a logarithmic time axis, colored by percentile from p1 through green `p50`, yellow `p99` and red `p99.9` to the dark blue maximum. Thin dark marks show the exact `p50`, `p90`, `p99`, `p99.9`, ..., so a single chart replaces separate p50 and p99 curves. With a fixed axis top, saturated loads run out of the plot.
- **High-DPI rendering**: 1800×1200 PNGs rendered with 2× supersampling (`TextRendering.SMOOTH`) or direct pixel output (`TextRendering.SHARP`), embedded IBM Plex Sans SemiBold font, automatic time unit selection (`ps`, `ns`, `us`, `ms`, `s`), and zero graphics dependencies beyond standard Java2D.
- **Java 17+**, single runtime dependency (`HdrHistogram`).

## Sample Gallery

See [`samples`](samples/README.md) for all curated datasets and regeneration scripts.

![exchange-core Spot latency ridgeline](samples/charts/exchange-spot-ridgeline-distribution.png)

![Switch 10G/25G latency density comparison](samples/charts/network-switches-density-distribution.png)

![Hashtables put resize percentiles](samples/charts/collections-hashtable-put-percentiles.png)

![Latency vs offered load](samples/charts/lines-load-latency.png)

![Latency percentiles vs offered load](samples/charts/gradient-exchange-load.png)

## Build

```text
mvn test
mvn package
```

Maven coordinates (once published):

```xml
<dependency>
    <groupId>exchange.core2</groupId>
    <artifactId>charts</artifactId>
    <version>0.1.0</version>
</dependency>
```

## Java API

```java
import exchange.core2.charts.ChartType;
import exchange.core2.charts.LatencyCharts;
import exchange.core2.charts.LatencyUnit;
import org.HdrHistogram.Histogram;
import java.nio.file.Path;

Histogram histogram = new Histogram(3);
histogram.setAutoResize(true);
histogram.recordValue(54_900); // picoseconds

LatencyCharts.writePng(histogram, LatencyUnit.PICOSECONDS,
        ChartType.DISTRIBUTION, Path.of("distribution.png"), "Network latency");
LatencyCharts.writePng(histogram, LatencyUnit.PICOSECONDS,
        ChartType.PERCENTILES, Path.of("percentiles.png"), "Network latency");
```

The time unit is passed explicitly because `Histogram` stores raw integers without unit metadata. For nanosecond values, use `LatencyUnit.NANOSECONDS`.

Additional options are passed to `writePng(..., title, TextRendering.SHARP, DistributionScale.LOGARITHMIC, PercentileRange.BALANCED, DistributionStyle.DENSITY)`. `DistributionScale` and `DistributionStyle` do not affect percentile charts.

For multi-series comparisons, use `LatencySeries` and `writeComparisonPng`:

```java
var series = java.util.List.of(
    new exchange.core2.charts.LatencySeries("Baseline", baselineHistogram, LatencyUnit.NANOSECONDS),
    new exchange.core2.charts.LatencySeries("Candidate", candidateHistogram, LatencyUnit.NANOSECONDS));
LatencyCharts.writeComparisonPng(series, ChartType.DISTRIBUTION, Path.of("comparison-distribution.png"),
        "Comparison", TextRendering.SMOOTH, DistributionScale.LOGARITHMIC,
        PercentileRange.BALANCED, DistributionStyle.RIDGELINE);
LatencyCharts.writeComparisonPng(series, ChartType.PERCENTILES, Path.of("comparison-percentiles.png"), "Comparison");
```

For a load sweep, pass one histogram per offered load to `writeGradientPng`:

```java
LatencyCharts.writeGradientPng(java.util.List.of(
        new LatencyCharts.LoadPoint(1.0, histogramAt1M, LatencyUnit.NANOSECONDS),
        new LatencyCharts.LoadPoint(2.0, histogramAt2M, LatencyUnit.NANOSECONDS)),
    Path.of("gradient.png"), "Load sweep", "LATENCY VS LOAD", "Offered load, M commands/s",
    400e6); // top of the time axis in picoseconds, 400 us; 0 fits it to the slowest sample
```

Series colors are deterministic from well-spaced hues and stay consistent across chart types for a given series order; input histograms may use different `LatencyUnit`s and are normalized onto shared scales.

## CLI & CSV Formats

`VivadoCsv.read(path)` returns a `Histogram` **in picoseconds**. Supported inputs:
- Vivado ILA CSV exports (`lat_sample_ps[31:0]` or `ila_lat_lo[31:0]`; `Radix -` rows are skipped and rows with `*_valid != 1` are excluded).
- Simple latency CSVs with header `latency_ps`, `latency_ns`, `latency_us`, `latency_ms` (or `value_...`), one positive sample per row.

`--gradient` reads a directory with one `<rate>.csv` per offered rate, in commands per second, with the columns `latency_ns,count`. The optional last argument is the top of the time axis in microseconds.

The CLI writes `<output-prefix>-distribution.png` and `<output-prefix>-percentiles.png`. You can pass a single CSV or a directory; optional arguments are `[title] [smooth|sharp] [linear|logarithmic] [balanced|tail|full] [histogram|density|ridgeline]` (or flags `--histogram`, `--density`, `--ridgeline`). Defaults: `smooth linear balanced histogram`.

```powershell
mvn -q package
$hdr = Join-Path $env:USERPROFILE '.m2/repository/org/hdrhistogram/HdrHistogram/2.2.2/HdrHistogram-2.2.2.jar'
java -cp "target/classes;$hdr" exchange.core2.charts.ChartsCli `
  samples/network/data/25g-optical-loop.csv out/25g-optical-loop "25G optical loopback"
java -cp "target/classes;$hdr" exchange.core2.charts.ChartsCli --compare --density `
  samples/exchange/data out/exchange-spot "exchange-core Spot" smooth logarithmic balanced
java -cp "target/classes;$hdr" exchange.core2.charts.ChartsCli --compare --ridgeline `
  samples/collections/art-keys out/art-keys "ART | get, 1M keys by density" smooth logarithmic balanced
java -cp "target/classes;$hdr" exchange.core2.charts.ChartsCli --lines `
  samples/lines/data/load-DIAMOND-p99.csv out/load-latency.png `
  "DIAMOND: p99 latency vs offered load" "LATENCY VS LOAD" "Offered load, M msg/s" "p99 latency (log scale)" log
java -cp "target/classes;$hdr" exchange.core2.charts.ChartsCli --gradient `
  samples/gradient/data out/gradient.png "exchange-core balanced profile" "LATENCY VS LOAD" 400
```

## Publishing to Maven Central

The POM includes project metadata, source and javadoc JARs, GPG signing, and `central-publishing-maven-plugin`. Publishing requires a verified `exchange.core2` namespace, a Central Portal token in `settings.xml` under `server id=central`, and a configured GPG key.

After updating `<version>` to a release version and verifying with `mvn -Prelease verify`, publish via `mvn -Prelease deploy` (`autoPublish=true`: the bundle is automatically published to Maven Central once validated).

## License

Code and sample assets: Apache License 2.0, see [LICENSE](LICENSE). Embedded IBM Plex font: SIL Open Font License 1.1, see [OFL.txt](src/main/resources/exchange/core2/charts/fonts/OFL.txt).
