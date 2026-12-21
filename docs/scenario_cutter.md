# Cutting scenarios while retaining routes

`org.eqasim.core.scenario.cutter.RunScenarioCutter` accepts `--skip-routing true`.
The default is `false`, which reroutes the retained trips after cutting.

With `--skip-routing true`, the cutter preserves unchanged legs, routes, vehicle
IDs and interaction activities. It trims affected routes instead of replacing
trips with unrouted legs. This is useful when cutting a scenario again after
rebuilding and routing its network.

* Access and egress walks are shortened at the extent boundary. Boarding stops,
  vehicle-access locations and the main journey remain unchanged when they are
  retained. The new origin time is advanced by the removed access-walk time,
  preserving arrival at the boarding stop or vehicle. Removing an egress-walk
  tail brings arrival forward.
* Network legs retain the applicable sub-sequence of links, including crossing
  links. The cutter still represents excluded sections using `outside` legs
  and activities. Repeated cuts recognize endpoints already on crossing links.
* PT passenger routes retain the last outside boarding stop before the first
  inside stop and the first outside alighting stop after the last inside stop,
  bounded by the passenger's original boarding and alighting stops. Exits and
  re-entries between these stops retain the full sequence. Line and route IDs,
  scheduled departure times and stop offsets remain consistent with the cut
  schedule. Access-only cuts preserve the original passenger route.
* Teleported legs are clipped geometrically, with distance and duration scaled
  to the retained fraction. A genuinely walk-only retained section stays walk.
* Boundary coordinates are preserved when assigning outside facilities, rather
  than moved to the centre of the nearest road link.

Input plans must already be routed and contain departure/travel times, as
required to locate and time crossings. For bikes only, when `bike` is included
in both `qsim.mainModes` and `routing.networkModes`, missing bike routes (including
old teleported routes) are prepared before validation and cutting. This uses
the configured bike travel time and disutility from `components.traffic.bike`.
Complete bike trips and other modes are left untouched. This preparation also
runs with `--skip-routing true`, since it is needed to locate crossings.

The cutter processes the population even
with `--skip-routing true`; this flag skips only final routing. The output is
validated in both modes.

## Transit schedules

Both cutter modes shift the vehicle start to the first retained arrival (or
departure when arrival is undefined). Subtracting the same shift from every
defined offset preserves absolute times and the first stop's dwell. A zero
terminal departure placeholder stays zero so an early vehicle can finish
without an extra wait. Repeating the cut at the same extent leaves times unchanged.

The cutter walks the original stop sequence to locate the retained link
occurrences. Passenger distances use the same path, excluding the boarding
link. Line, route and departure attributes survive cutting and Swiss scenario
lightening. The cutter preserves supplied directions and stop permissions.
Missing GTFS metadata must be supplied during conversion.

## One-way border endpoints

Car-only terminal connectors are recognized by their complete XML link ID:
`borderEndpoint:in:<original_link_id>` is an entrance/source and
`borderEndpoint:out:<original_link_id>` is an exit/sink. Only the prefix is
interpreted; suffixes containing colons and the original marker attribute are
preserved. The marker alone does not specify a direction.

Minimum-network construction requires an entrance to reach the ordinary reference
network, and an exit to be reachable from it. Ordinary required links retain their
two-direction requirement. Route-interior links are retained as part of their
journey rather than treated as additional departure/arrival anchors. Cleaning
keeps the ordinary strongly connected core and valid directed terminal corridors,
without creating return links or adding modes.

When terminals are present, the cutter's car router uses the same directional
connectivity rules instead of requiring sources/sinks to be strongly connected.
Network consistency checks remain enabled. Unreachable terminals and worker
failures abort the cut with link, mode and direction diagnostics; partial
minimum-network results are not used.
