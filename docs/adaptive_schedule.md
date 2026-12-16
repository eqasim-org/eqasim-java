# Adaptive public-transport routing timetable

`SwitzerlandConfigurator` registers `adaptiveSchedule`, disabled by default.
This optional QSim module learns expected PT stop times from traffic, so routing
can reject bus-to-train connections that no longer fit the expected arrival.
It does not change GTFS or the operating MATSim transit schedule.

```xml
<module name="adaptiveSchedule">
    <param name="enabled" value="true" />
    <param name="updateInterval" value="5" />
    <param name="minimumObservations" value="3" />
    <param name="learningRate" value="0.5" />
    <param name="maximumDelaySeconds" value="3600" />
    <param name="modes" value="" />
    <param name="updateAtLastIteration" value="true" />
    <param name="writeOriginalSchedule" value="true" />
    <param name="writeAdaptiveSchedule" value="true" />
</module>
```

The config writer includes comments for every parameter. Command-line overrides
use the normal form, e.g. `--config:adaptiveSchedule.enabled true` and
`--config:adaptiveSchedule.updateInterval 5`.

## Eligibility

Learning requires `enabled=true`, `transit.useTransit=true`, and `mobsim=qsim`.
Only PT service routes with network itineraries outside SBB's
`deterministicServiceModes` are eligible. Passenger modes such as `pt` are not
service modes such as `bus`. `modes` optionally filters the service modes with a
comma-separated list; empty selects all eligible modes. QSim's `mainModes` alone
is not used to identify buses: SBB transit can run network vehicles separately.
DSim and deterministic/teleported service routes do not learn delays.

## Learning and routing

Vehicle driver-start events identify the line, route and departure. Arrival and
departure events identify each stop occurrence, including repeated stops on a
loop. Observations are actual event time minus the **original** departure time
and stop offset. Negative delays are clipped to zero; positive delays are capped
at `maximumDelaySeconds`. Only aggregate sums and counts are retained, not events.

After each `updateInterval` completed iterations (including the first iteration),
window means with at least `minimumObservations` are smoothed as
`estimate = previous + learningRate * (windowMean - previous)`. Counters are cleared
at each update. Missing/insufficient observations retain the previous estimate.
For `firstIteration=0`, interval 5 updates after iterations 4, 9, 14, etc.
`updateAtLastIteration` additionally consumes the last partial window. All delay
estimates are relative to the original timetable, so repeated observations do not
add the same delay again. Stop arrivals/departures are constrained to remain
chronological. Other service modes, departures, IDs, boarding/alighting rules,
transfer times and network paths are retained.

MATSim route stop offsets are shared by all departures of that route. This module
therefore estimates **route/stop means across departures**, not departure-specific
or time-of-day predictions. This preserves identifiers and compatibility with the
operating timetable. It is an expected timetable, not a service optimization or
a guarantee against missed transfers. Departures with very different congestion
levels may need separate input route patterns for more detailed predictions.

A separate immutable timetable version is published after mobsim and before
subsequent replanning. Existing Raptor routing wrappers detect its version and
replace their worker routers, sharing new Raptor data. Unmonitored routes and
unchanged stop records are shared read-only. For timing-only updates the Rust
adapter also reuses the served stops, spatial index and serialized walking
transfers. A MATSim schedule change invalidates those data.

The Rust runtime waits for active queries and leg conversion to finish before
replacing a native timetable. It exports the new snapshot, releases the old
native index, then opens the replacement. This avoids holding two complete
native indexes at once. A failed open is reported to the caller. A subsequent
request can retry a fresh build. Large timetables still require preprocessing
on each refresh.

Only agents whose PT alternatives are routed again benefit from new information;
this module does not force all agents to replan. Existing timetable predictions
continue to depend on the traffic and dwell-time behavior of the physical engine.

## Outputs

Normal `output_transitSchedule.xml.gz` remains the operating timetable. At shutdown:

- `original_transitSchedule.xml.gz`: original operating schedule;
- `adaptive_transitSchedule.xml.gz`: latest expected routing timetable.

Each extra file has its own config switch. Extra schedules are written only when
at least one eligible network PT route exists. The adaptive file is not called
“optimal”: no departure optimization or frequency optimization is performed.
Scenario cleanup/restoration does not need to undo schedule changes because the
live operating schedule is never modified.

## Serialization and validation

The standard MATSim XML writer writes fractional offsets at whole-second precision, so
reloaded exported predictions can differ by less than one second from the
in-memory timetable. Some inputs use zero for an unused final-stop departure
offset even when arrival is positive. The routing copy normalizes these terminal
placeholders to maintain chronology; large differences in those fields are not
observed bus delays. The original operating schedule is preserved.

See [the three-iteration Geneva validation](adaptive_schedule_validation.md) for
measured update/reload times, export comparisons and reproducibility details.
