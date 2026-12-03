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
