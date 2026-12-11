# Precomputed walking and cycling

The walking and cycling modules select precomputed routing through their `type`.
There is no separate precomputed activation module. `SwitzerlandConfigurator`
installs both mode modules and their shared data bindings.

```xml
<module name="swissWalking">
    <param name="type" value="precomputed" />
    <parameterset type="precomputed">
        <param name="file" value="routing/walk.csv.gz" />
    </parameterset>
</module>
<module name="swissCycling">
    <param name="type" value="precomputed" />
    <parameterset type="precomputed">
        <param name="file" value="routing/bike.csv.gz" />
        <param name="routed" value="true" />
    </parameterset>
</module>
```

Paths resolve relative to the config file. Adaptation and final output rebase
existing references when moving a config, so they still locate the same CSV files. Walking also supports `mobis` (default)
and `teleportation`; cycling also supports `network` and `teleportation` (default
for new cycling groups). Files are read only when that mode selects `precomputed`.
Missing paths for a selected precomputed mode fail before simulation.

`routed=true` selects network bikes in QSim; `false` uses only imported metrics
without a network query. DSim **always teleports precomputed bikes**, regardless of
this baseline flag or `--dsim-simulate-bikes`. If the baseline is routed, final
export builds missing routes on the restored network. A teleported baseline stays
teleported in the output. See [walking and cycling configuration](walking.md).

## Input files

Use UTF-8, **comma-separated CSV** with a header, optionally compressed as `.csv.gz`.
Quoted fields follow normal CSV escaping. Both files have the same columns:

| Column | Meaning |
| --- | --- |
| `person_id` | Exact MATSim person ID, as text. |
| `trip_id` | Stable trip ID, as text; see below. |
| `origin_facility_id` | Origin activity's MATSim facility ID. |
| `destination_facility_id` | Destination activity's MATSim facility ID. |
| `distance_m` | Complete trip's routed distance in metres. |
| `travel_time_s` | Complete trip's travel time in seconds. |

```csv
person_id,trip_id,origin_facility_id,destination_facility_id,distance_m,travel_time_s
10001,0,home_10001,work_125,3200,840
10001,1,work_125,home_10001,3300,900
```

There is no mode or departure-time column: files identify the mode and metrics
are static. Provide separate rows for different directions and trips, including
alternatives for trips initially made by car or PT. IDs preserve case and leading
zeros. Metrics must be finite, nonnegative, and representable as floats. Duplicate
person/trip keys, missing required columns, and malformed rows fail initialization
with the file and line number. Additional columns are allowed.

`trip_id` is the origin main activity's `trip_id` attribute, following MATSim's
trip-attribute convention and the population-routing preprocessing tools. Missing
IDs are assigned the **zero-based index among trips between main activities**
(`0`, `1`, ...), separately for each plan. Existing IDs are kept. The scenario
cleaner and normal plan copying preserve them. Changing activity sequences or
locations requires regenerating the data. New cloned-person IDs need their own
rows or use normal routing.

Both facility IDs must match the current request. Coordinate-only activities
without facility IDs cannot match. Unmatched persons, trips, or endpoints use
the configured teleportation fallback (or the network router for routed bikes); network access/egress walking with different endpoints therefore
does not consume full-trip walking metrics.

## Runtime behavior

Files are loaded once into shared tables using float metrics and MATSim ID
references. Walk and teleported-bike hits immediately produce fresh generic routes.
There is no per-query I/O or per-thread copy of the metric tables.

For network bikes, only the network path search is cached as integer link-ID
indices, shared across workers and iterations for that person/trip. Concurrent
first requests calculate one path. MATSim constructs the itinerary on every
request, computing access/egress with the normal teleportation settings at the
requested departure time. No access/egress legs, times, distances, or interaction
activities are cached. Changed network access/egress links trigger a new path
search. Router scratch space remains private to each worker and is initialized
only when an uncached path is needed. The path cache lasts for this simulation run.

Bike metrics describe the **whole trip, including access/egress**. Access/egress
legs and zero-duration interaction activities are retained. Their normal metrics
are deducted from the supplied totals; the remainder belongs to the bike leg.
Access/egress keep the usual teleportation time and distance. When access alone
exceeds a supplied total, the corresponding bike contribution is zero; the full
trip then exceeds that imported total rather than shortening access/egress.
The Swiss bike predictor sums the full chain. Ordinary bike predictions remain unchanged.
Straight-line distance utility effects remain based on straight-line distance.

Physically simulated bikes still move according to the network engine's link
speeds and traffic. Imported planned time does not force realized travel time.
The external service's path is not imported: MATSim chooses the link sequence.

DSim precomputed-bike teleportation requires no bike path search during the run. If final export
restores network bikes, missing-bike routing uses these metrics and a fresh cache
on the restored network. Paths from the temporary DSim layer cannot leak into the
export cache. Both contexts share the loaded metric tables.

Internal PT walking is unaffected. This module does not restore PT itinerary caching.
