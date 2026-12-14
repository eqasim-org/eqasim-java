# Geneva adaptive-schedule validation — 2026-12-14

This records a completed functional/timing validation of `ch_cmdp.RunSimulation`.
It is not a simulation-speed comparison against an adaptive-disabled baseline.

## Scenario and execution

- Source: `C:/Users/dabdelkader/Desktop/work/codes/geneva/geneva_config.xml`.
- Full input population: 154,114 people; no population sampling was added.
- QSim, iterations 0–2, 30 simulated hours per iteration, 8 global/QSim workers,
  `JAVA_TOOL_OPTIONS=-Xmx10g`.
- Network-parameter application, original model parameters, strategy weights and
  their startup schedule were retained. Early-iteration mode-choice participation
  is increased to 17% by the existing strategy-weight listener.
- SBB deterministic modes remain funicular, other, subway, rail, ferry, cable-car,
  tram and gondola; buses run on the network. The module selected 6,238 routes.
- Rust routing enabled, with 6,639 served stops and 15,224 departures.
- Adaptive scheduling enabled with interval 1. Other settings retained their
  defaults: minimum observations 3, smoothing weight 0.5, delay cap 3,600 s.
- Optional event, plan, trip and graph iteration outputs were disabled. The normal
  utility-writer setting was retained. Final scenario and adaptive exports were enabled.

A temporary config was made under `target/adaptive-geneva-validation`; original
scenario/config files were not edited. Its input file references were rebased,
the retired `swissPtRouteCache` config section was removed, and GIS helper paths
were pointed at the existing `eqasim` Conda Python (with its DLL directory on
PATH). This allowed the original network-parameter settings to run. Earlier
interrupted diagnostic attempts are excluded from the results below.

The executable classpath used current `switzerland/target/classes` and
`core/target/classes` followed by the standalone jar for dependencies. The final
standalone jar was subsequently rebuilt and the focused tests rerun. The bundled
native library and the Rust checkout's shipped Windows library both identify
source commit `9c948d9a4e20555bf531abf7c3c3c88665feef85`.

## Update and reload measurements

Times are logged elapsed wall-clock times, not summed routing worker time.
Mean shifts include all 148,670 eligible arrival offsets, including unchanged ones.

| Completed iteration | Version | Learning/copy/summary (s) | Changed arrival offsets in memory | Mean arrival shift (s) | Maximum arrival shift (s) |
| --- | --- | --- | --- | --- | --- |
| 0 | 1 | 0.2998593 | 14,083 | 12.97147 | 1,800 |
| 1 | 2 | 0.0746520 | 15,550 | 20.94166 | 2,700 |
| 2 | 3 | 0.0472237 | 16,341 | 25.29858 | 3,150 |

Rust preparation took 1.06051 s initially, 1.37800 s when routing first consumed
version 1, and 0.59458 s for version 2. Final version 3 was exported; no further
replanning requested it, so no unnecessary native rebuild was performed.
The two adaptive native reloads plus the three learning updates took 2.39431 s
in total. This excludes continuous event collection and Java route conversion;
there was no disabled-baseline run to isolate total overhead.

The updated timetable served 109,099 native queries in iteration 1 and 114,601 in
iteration 2. Existing worker adapters refreshed successfully without invalid-handle
or closed-router errors. Empty results follow the existing walking-fallback policy.

For context, stopwatch mobsim times were 1:52, 1:48 and 2:16; replanning took
6:00 and 6:34. These are observations of this run, not comparative performance
claims. Rust validation/build work overlapped startup and a portion of the first
mobsim, but was stopped before the measured adaptive updates/reloads. Startup with
network parameters active was much slower than the timetable updates themselves.

## Independent export comparison

`compare_schedules.py` parsed the input and both exported schedules independently
of the Java implementation. Stop identifiers/modes, arrival/departure offsets and
departure records were checked.

- Original exported offsets equal the source offsets.
- Departure IDs, scheduled departure times and vehicle references are unchanged
  in both exports.
- Rail, tram, ferry and funicular stop times are unchanged.
- In the adaptive XML, 15,144 bus arrival offsets differ: mean shift across all bus
  arrival offsets 25.24682 s; among changed offsets, mean 247.85030 s, median 28 s,
  95th percentile 1,503 s and maximum 3,150 s.
- 14,973 operational departure offsets change, with a maximum shift of 3,150 s.
- Another 6,112 changed departure fields are unused terminal placeholders: the
  input stores departure offset zero even though arrival is positive. The routing
  copy normalizes these fields to maintain chronology. Their largest difference,
  8,186 s, is a placeholder correction, not an observed bus delay. The original
  export retains the input values.

The standard MATSim XML writer writes fractional offsets at whole-second precision. This
explains the small difference between in-memory diagnostics and parsed export
counts/means. Configured observation thresholds also matter: with interval 1 and
minimum observations 3, a route with one departure does not learn from that window.
An unchanged offset therefore does not necessarily mean that every bus was on time.
These predictions are route/stop means across departures, not departure-specific
predictions or a guarantee against missed connections.

## Tests and artifacts

The Java checks cover original-schedule isolation, event-derived observations,
smoothing, minimum samples, clipping, repeated stop IDs, chronology, interval/final
updates, exports and config round trips, CLI activation without a pre-existing
module section, DSim/deterministic no-ops, existing Raptor/Rust worker refresh,
concurrent native queries, terminal placeholders, and a real two-iteration SBB/QSim
run. Existing routing and runtime/export checks were also run. The optional
external benchmark test was skipped; the actual JNI tests were enabled.

Rust workspace validation passed 47 tests, including new repeated/concurrent
workspace reuse across immutable timetable versions. Formatting, strict Clippy
and a release CLI smoke test passed. The native open/query/close API already
supports independent immutable handles, so no ABI or algorithm change was needed.

Local artifacts (not committed because they contain scenario data):

- `target/adaptive-geneva-validation/rust-console.log`
- `target/adaptive-geneva-validation/rust/stopwatch.csv`
- `target/adaptive-geneva-validation/rust/original_transitSchedule.xml.gz`
- `target/adaptive-geneva-validation/rust/adaptive_transitSchedule.xml.gz`
- `target/adaptive-geneva-validation/rust_comparison.json`
- `target/adaptive-geneva-validation/rust_changed_offsets.csv`
- `target/adaptive-geneva-validation/compare_schedules.py`
- `target/adaptive-geneva-validation/final-java-tests.log`
- `target/adaptive-geneva-validation/final-adaptive-regression.log`

Reproduce the schedule comparison with
`python target/adaptive-geneva-validation/compare_schedules.py rust`.
