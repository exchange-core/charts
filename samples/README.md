# Curated Sample Datasets and Charts

A compact set of CSV captures and rendered PNGs demonstrating every chart mode across network, data-structure, exchange-engine, and load-sweep benchmarks.

| Domain | Input CSVs | Charts |
| --- | --- | --- |
| **Network** (Vivado ILA `lat_sample_ps`) | [`network/data`](network/data) | [Single distribution](charts/network-single-distribution.png) · [Single percentiles](charts/network-single-percentiles.png) · [Switch KDE comparison](charts/network-switches-density-distribution.png) |
| **Collections** (`art-keys`, `hashtable-put`) | [`collections/art-keys`](collections/art-keys) · [`collections/hashtable-put`](collections/hashtable-put) | [ART KDE (linear)](charts/collections-art-keys-density-distribution.png) · [ART Ridgeline (log)](charts/collections-art-keys-ridgeline-distribution.png) · [Put resize percentiles](charts/collections-hashtable-put-percentiles.png) |
| **Exchange Engine** (`exchange-core` Spot, Xeon Gold 6244) | [`exchange/data`](exchange/data) | [Spot KDE (log)](charts/exchange-spot-density-distribution.png) · [Spot Ridgeline (log)](charts/exchange-spot-ridgeline-distribution.png) · [Spot percentiles](charts/exchange-spot-percentiles.png) |
| **Load & Capacity Curves** (`--lines`) | [`lines/data`](lines/data) | [Latency vs offered load](charts/lines-load-latency.png) · [Capacity vs readers](charts/lines-readers-capacity.png) |
| **Percentile gradient** (`--gradient`, `exchange-core` balanced profile, Xeon Gold 6244, one JVM) | [`gradient/data`](gradient/data) | [Latency percentiles vs offered load](charts/gradient-exchange-load.png) |

## Regenerating

From the repository root after `mvn package`:

```bash
bash samples/render.sh
```
