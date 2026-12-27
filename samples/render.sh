#!/usr/bin/env bash
# Regenerates all curated charts under samples/charts/ from samples/*/data after `mvn package`.
set -euo pipefail
cd "$(dirname "$0")/.."

HDR="$HOME/.m2/repository/org/hdrhistogram/HdrHistogram/2.2.2/HdrHistogram-2.2.2.jar"
SEP=":"
if [[ "${OS:-}" == "Windows_NT" ]] || uname -s | grep -qiE "mingw|msys|cygwin"; then
  export MSYS_NO_PATHCONV=1
  SEP=";"
  if command -v cygpath >/dev/null 2>&1; then
    HDR="$(cygpath -w "$HOME")/.m2/repository/org/hdrhistogram/HdrHistogram/2.2.2/HdrHistogram-2.2.2.jar"
  fi
fi
CP="target/classes${SEP}${HDR}"

cli() {
  java -cp "$CP" exchange.core2.charts.ChartsCli "$@"
}

mkdir -p samples/charts

cli samples/network/data/25g-optical-loop.csv samples/charts/network-single \
  "25G optical loopback" smooth linear balanced histogram

cli --compare --density samples/network/data samples/charts/network-switches-density \
  "Switch 10G/25G latency comparison" smooth linear balanced

cli --compare --density samples/collections/art-keys samples/charts/collections-art-keys-density \
  "ART | get, 1M keys by density" smooth linear balanced

cli --compare --ridgeline samples/collections/art-keys samples/charts/collections-art-keys-ridgeline \
  "ART | get, 1M keys by density" smooth logarithmic balanced

cli --compare samples/collections/hashtable-put samples/charts/collections-hashtable-put \
  "Hashtables | put at 1M ops/s, growing to 4M entries" smooth logarithmic balanced

cli --compare --density samples/exchange/data samples/charts/exchange-spot-density \
  "exchange-core Spot (1 RE / 1 ME) | Xeon Gold 6244, JDK 27" smooth logarithmic balanced

cli --compare --ridgeline samples/exchange/data samples/charts/exchange-spot-ridgeline \
  "exchange-core Spot (1 RE / 1 ME) | Xeon Gold 6244, JDK 27" smooth logarithmic balanced

cli --lines samples/lines/data/load-DIAMOND-p99.csv samples/charts/lines-load-latency.png \
  "DIAMOND: p99 latency vs offered load" "LATENCY VS LOAD" "Offered load, M msg/s" "p99 latency (log scale)" log

cli --lines samples/lines/data/readers-capacity.csv samples/charts/lines-readers-capacity.png \
  "MULTICAST: sustained load with p99 under 10 us" "CAPACITY VS READERS" "Consumers reading every message" "M msg/s" linear

cli --gradient samples/gradient/data samples/charts/gradient-exchange-load.png \
  "exchange-core balanced profile (1 RE / 3 ME) | Xeon Gold 6244" "LATENCY VS LOAD, ONE JVM" 400

rm -f samples/charts/network-switches-density-percentiles.png \
      samples/charts/collections-art-keys-density-percentiles.png \
      samples/charts/collections-art-keys-ridgeline-percentiles.png \
      samples/charts/collections-hashtable-put-distribution.png \
      samples/charts/exchange-spot-ridgeline-percentiles.png
mv -f samples/charts/exchange-spot-density-percentiles.png samples/charts/exchange-spot-percentiles.png
