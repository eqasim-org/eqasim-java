# Named network parameters

The config module is now `eqasim:networkParameters`. `activate` selects whether
parameters are applied, `objective` selects the components, and `calibrate`
selects which components are updated. An empty `calibrate` applies stored values.
Java package names remain unchanged. Rename the old XML module explicitly;
using `eqasim:networkCalibration` is rejected rather than silently disabling it.

Penalty and freespeed parameter sets each accept a single `regionsFile`:

```xml
<module name="eqasim:networkParameters">
  <param name="activate" value="true"/>
  <param name="objective" value="penalty,freespeed"/>
  <param name="calibrate" value="penalty,freespeed"/>
  <param name="countsFile" value="counts.csv"/>
  <parameterset type="costCalibration">
    <param name="regionsFile" value="penalty_regions.gpkg"/>
    <param name="regionIoPython" value="python"/>
    <param name="resetPenaltiesToZeros" value="false"/>
  </parameterset>
  <parameterset type="freespeedCalibration">
    <param name="regionsFile" value="speed_regions.parquet"/>
    <param name="regionIoPython" value="python"/>
    <param name="observedTripsFile" value="observed_trips.csv"/>
    <param name="resetFactorsToOne" value="false"/>
  </parameterset>
</module>
```

Paths resolve against the MATSim config. GeoPackage (`.gpkg`, first vector layer)
and GeoParquet (`.parquet` or `.geoparquet`) are supported. Geospatial I/O uses
GeoPandas and PyArrow in `regionIoPython`; install those in that executable's
environment. This process runs only when reading/writing tables, never during
routing or individual calibration updates. No external Python process is needed
when reusing only network link attributes without a region table.

## Table schema

Each row has a unique, nonempty, case-sensitive `name`. Region names must not
contain semicolons or line breaks. Polygon and MultiPolygon geometries must be
valid. Polygon files must declare a CRS, which is transformed to the scenario CRS.
A table containing only the geometry-free `global` row needs no CRS transformation.
Rows cannot overlap at a classified link midpoint; ambiguous links cause an
error rather than depending on file order. Boundaries are included.

The reserved row `global` has null geometry. It covers links outside all supplied
polygons and is also the sparse-group fallback. If omitted, it is created with
default metadata and included in output.

For each of `motorway`, `primary`, `secondary`, `tertiary`, `residential`, supply:

| Column | Meaning |
|---|---|
| `<road>` | Optional initial value. Missing values use the network/default. |
| `<road>_min` | Minimum calibrated value for this region and road group. |
| `<road>_max` | Maximum calibrated value for this region and road group. |

Penalty values are fractions of freeflow travel time (`0.15` means a 15% routing
penalty), not percentages. Speed factors multiply the original freespeed (`1.2`
means 20% faster). Use separate tables for these different units. Bounds default
to `[0, 0.25]` for penalties and `[0.5, 1.3]` for speeds when a cell is absent.
Special regions inherit global bounds for missing bound cells. Supply explicit
global bounds to change the default region's range.
Bounds constrain calibration updates. Fixed-mode replay preserves finite initial
values even outside those bounds: a sparse region may inherit a global value
outside its own calibration range. This makes the exported table reusable.

Motorway groups include trunk roads and their ramps; primary, secondary and
tertiary include their `_link` variants. Residential includes unclassified,
living_street, service and track. The existing lane/speed promotion from the
fifth to the fourth group is retained. Group assignment is frozen from the input
network so parameter changes cannot move links between groups.

## Lifecycle and fallback

Links are classified once using a spatial index. Indexes and geometries are
released immediately afterward; immutable group keys are shared across links
and routing copies. No automatic municipality or urban/rural split remains.
Provide urban areas as explicit named polygons when desired.

Penalty groups with fewer than `minObservationsSpecialRegion` positive count
stations fall back to the same road group in `global`. Speed groups with fewer
than `minTripsPerGroup` accepted observed trips on the first calibration update
also fall back to `global`; that mapping is then fixed. Each observed trip counts
once per original group, regardless of how many links it crosses there.

Initial table cells override grouped network `penalty` and `speedFactor`
attributes. Missing values default to zero penalty / unit speed factor. Setting
`resetPenaltiesToZeros` ignores initial penalties. Setting `resetFactorsToOne`
ignores initial speed factors: one, rather than zero, is the neutral multiplier.
Fixed operation without a table uses each link's stored attributes directly.

Normal final-iteration handling still restores original network freespeeds and
stores speed factors and penalties in link attributes before network export.
Shutdown additionally writes `final_penalty_regions.gpkg` / `.parquet` and
`final_freespeed_regions.gpkg` / `.parquet` when their inputs were supplied.
Geometry, CRS, other source columns and bounds are retained, with updated values
for each road group. Supplemental CSV diagnostics use region and road names.

## Migration

Replace `specialRegionPath` lists, `factorsFile` and `penaltiesFile` with
`regionsFile`. Move `minFactor`, `maxFactor`, `minPenalty`, `maxPenalty` into table
columns. Remove `minObservationsUrbanRural`. These are no longer XML parameters.
Numeric region identifiers and `isUrban`/`municipalityType` group columns are
replaced by named regions. Existing link attributes remain reusable without
region files when calibration is disabled.

The Switzerland config adapter accepts `--penaltyRegionsFile` and
`--speedRegionsFile` instead of the previous special-region path-list options.

## Default update schedule

Penalty calibration starts at `warmupIterations=10` with `updateInterval=3`.
Every `updateIntervalIncreasePeriod=30` iterations after the start, the interval
increases by one. Each new block begins with an update:

| Iterations | Update interval | Scheduled updates |
|---|---|---|
| 10–39 | 3 | 10, 13, …, 37 |
| 40–69 | 4 | 40, 44, …, 68 |
| 70–99 | 5 | 70, 75, …, 95 |
| 100–120 | 6 | 100, 106, 112, 118, **120** |

`endIteration=120` always receives a final update, even outside the regular
schedule; penalties remain applied afterward without further updates. All three
schedule settings and the end iteration can be overridden. Set
`updateIntervalIncreasePeriod=0` to retain a constant update interval.

Freespeed calibration keeps its five-iteration update interval starting at 30.
Its default `keepFrozenFromIteration` is now 120: a group that is frozen from
that iteration onward remains frozen permanently. This threshold does not
force every group to stop updating, and scheduled trip routing continues.

## Alternative penalty model (V2)

`costCalibration.version` selects `v1` (default, the existing independent group
controller) or `v2` (feature-based feedback). Only the selected implementation is
constructed. Both use the same activation, update schedule, link-type multipliers
and freespeed-calibration suppression mechanism.

```xml
<parameterset type="costCalibration">
  <param name="version" value="v2"/>
  <!-- Optional: named polygons, initial factors and region/road bounds. -->
  <param name="regionsFile" value="penalty_regions.gpkg"/>
  <parameterset type="penaltyCalibrationV2">
    <param name="regularization" value="0.05"/>
    <param name="regionalRegularization" value="0.5"/>
    <param name="smoothing" value="0.3"/>
    <param name="noImprovementPatience" value="3"/>
  </parameterset>
</parameterset>
```

The nested parameter set is optional; its defaults apply when omitted. V2 uses:

```
factor(link) = clip(roadCoefficient[road]
                    + cityCenterCoefficient * city_center_score / 3
                    + regionRoadOffset[region,road], regionRoadMin, regionRoadMax)
addedRoutingCost(link) = length / currentFreespeed * factor(link)
```

The global region has zero regional offsets, anchoring the model. There are five
shared road coefficients, one shared city-centre coefficient and five offsets per
special region (one per road category). Thus a region's primary-road penalty can
increase while its secondary/residential penalties decrease. The city-centre
coefficient is shared across all categories and regions; no urban/rural feature
is included. `city_center_score` is an ordinal link attribute: 0 outside
centres, 1 small centres, 2 larger centres, 3 the centres of major cities. A
coefficient of 0.12 adds factor 0.04 at score 1 and 0.12 at score 3. City-centre
and region-by-road coefficients can have either sign; resulting link factors are bounded and
nonnegative. V2 raises negative lower bounds to zero and rejects negative upper
bounds, negative input penalties and negative link-type multipliers. Numeric
attributes or numeric strings representing integers 0–3 are accepted. Missing
scores use 0 with one summary warning; invalid scores fail with the link ID.
Scenario cleanup preserves the attribute.

When initialization requires fitting individual network values or incomplete
region inputs, initial factors can change when the inputs cannot be represented
by the shared model. Complete region factors are reproduced directly as described
below. `resetPenaltiesToZeros=true` ignores both
sources and saved coefficients, starting from zero before applying the bounds.
Sparse region/road groups retain the existing count-threshold fallback to global.

Each normal iteration supplies station-level simulated flows in the same units
and sample scaling as V1. An exponential moving average is updated at every
iteration through `endIteration`, including warmup iterations. At scheduled
updates the controller fits a joint coefficient correction to the bounded error
`tanh(log((smoothedFlow + epsilon)/(observedCount + epsilon))/h)`, using the
existing `robustErrorEpsilon` and `robustErrorThreshold`. Observation weights are
normalized before the small ridge solve. Shared road coefficients are anchored
to initialization; centrality and regional offsets shrink towards zero. This is
feedback on station errors, not an estimated gradient of the traffic simulator.
It does not add routing, alternate-path generation or extra simulation runs.

Updates use the existing decaying learning-rate parameters and cap changes in
the unbounded link factor by `maximumPenaltyUpdate` over all regions, roads and
scores. Saturated stations do not push coefficients further into their bound.
After three scheduled evaluations without improvement by default, the best
evaluated coefficient vector is restored and the gain is halved; that explicit
rollback can exceed the normal update cap. The comparison uses smoothed,
weighted log-cosh count loss plus parameter regularization. It is a stabilization
heuristic: changes in demand, freespeeds and replanning can affect the comparison,
so convergence and real-network accuracy must be evaluated empirically.

Only link factors (floats) are read during routing; scores use bytes and feature
rows are shared across links. Link freespeeds remain read at query time, so
freespeed calibration continues to affect the penalty's travel-time scale.
No features or polygons are queried by the router.

Outputs include per-update and final `penalty_v2_coefficients.csv` and
`penalty_v2_stations.csv` files, with named roads/regions and station errors.
Coefficients describe the next iteration's model; errors describe flows already
observed. Individual base factors are persisted as `penalty` link attributes at
the end of the final iteration before MATSim's network writer. Fixed operation
without a table replays those factors exactly, needs no counts or centre scores,
and applies ramp/trunk multipliers once. The same attributes can also be replayed
with V1.

## Simple files and source priorities

The geometry table is the common human-editable input for both versions: name,
geometry, five region/road factors and their bounds. V2 outputs mean applied
factors there for analysis, without adding coefficient columns.

V2 coefficients are JSON metadata **inside the same file**. Only `regionsFile`
is needed, and export produces `final_penalty_regions.gpkg` or `.parquet`, with
geometry, factors, bounds and the model together. No JSON sidecar is generated
or automatically loaded.

GeoPackage stores the JSON in the standard `gpkg_metadata` extension, with
`mime_type=application/json`, `md_standard_uri=https://eqasim.org/network-parameters/penalty-model/v1`
and a package-wide entry in `gpkg_metadata_reference`. GeoParquet stores UTF-8
JSON in the footer's key/value metadata under `eqasim:penaltyModel`, retaining
the standard GeoParquet geometry metadata and other source footer keys. These
entries do not add columns to the visible region table. GIS tools that rewrite
files may discard custom metadata; if it is absent, V2 initializes from factors.

For inspection/editing with Python, use `sqlite3` to select `metadata` from
`gpkg_metadata` by the URI above, or
`pyarrow.parquet.read_metadata(path).metadata[b'eqasim:penaltyModel']` for Parquet.

An explicit legacy `coefficientsFile` (nested `penaltyCalibrationV2`, relative to
config) remains supported and takes precedence over embedded JSON. Without any
geometry table, calibration can still export a single standalone
`final_penalty_v2_model.json` for its global model. Regional model entries require
matching names in `regionsFile`.
To migrate an existing sidecar, set `coefficientsFile` to that JSON for one run;
then use the exported region file and clear the explicit setting.

The JSON structure is:

```json
{
  "schemaVersion": 1,
  "purpose": "calibration-model",
  "roadCoefficients": {
    "motorway": 0.02, "primary": 0.1, "secondary": 0.08,
    "tertiary": 0.05, "residential": 0.04
  },
  "cityCenterCoefficient": 0.06,
  "regionalCorrections": {
    "Geneva": {
      "motorway": 0, "primary": 0.03, "secondary": -0.01,
      "tertiary": 0, "residential": 0
    }
  },
  "globalFallbacks": { "Geneva": ["residential"] }
}
```

Unless `resetPenaltiesToZeros=true`, source priorities are:

| Operation | Priority |
|---|---|
| Calibration | Embedded JSON model (or explicit legacy JSON), legacy coefficient columns, region factors, network penalties, zero |
| Fixed replay | Each present link penalty (including zero), JSON/legacy model, region factors, zero |

Fixed replay preserves stored link values without clamping; bounds constrain
modeled factors. Missing link values use the fallback model without updating its
coefficients. Complete region factors initialize exactly: city-centre coefficient
zero, shared road coefficients from global (or zero), regional corrections equal
regional minus global factors. Incomplete region inputs use least-squares
projection with network/zero fallback. Network-only calibration fits individual
stored values; fixed network-only operation does not fit.

Mixed fixed replay exports its model with `purpose=fallback-model`: it describes
fallback predictions, not authoritative individual link values. Calibration skips
such a model and initializes from region/network values. Pure network replay
exports no inferred or stale model. `output_network` is the exact restart source.

Old embedded `v2_*` columns remain readable when no JSON model is present;
new exports remove them. Earlier shared regional offsets initialize all five
corrections. Partially populated per-road metadata is rejected.
