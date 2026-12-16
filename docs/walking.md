# Walking and cycling routing

`SwitzerlandConfigurator` installs `routing.walk.WalkModule` and
`routing.bike.BikeModule`. Each mode owns its strategy and parameter sets. The
[precomputed routing documentation](precomputed_routing.md) describes the CSV schema,
matching, shared storage, caching and whole-trip metric semantics.

| Config group | `type` choices | Default |
| --- | --- | --- |
| `swissWalking` | `mobis`, `teleportation`, `precomputed` | `mobis` |
| `swissCycling` | `network`, `teleportation`, `precomputed` | `teleportation` for a new group |

Old scenarios without a cycling group retain their MATSim mode settings. All
walking strategies remain teleported. PT retains its internal walking calculations.

```xml
<module name="swissWalking">
    <param name="type" value="mobis" />
    <parameterset type="mobis">
        <param name="v0_m_s" value="1.430" />
        <param name="k" value="3.159" />
        <param name="uphill_penalty" value="0.870" />
        <param name="flat_grade" value="0.002" />
        <param name="detour_factor" value="1.311" />
    </parameterset>
    <parameterset type="teleportation">
        <param name="speed_m_s" value="1.3" />
        <param name="distanceFactor" value="1.3" />
    </parameterset>
    <parameterset type="precomputed">
        <param name="file" value="routing/walk.csv.gz" />
    </parameterset>
</module>
<module name="swissCycling">
    <param name="type" value="precomputed" />
    <parameterset type="teleportation">
        <param name="speed_m_s" value="4.0" />
        <param name="distanceFactor" value="1.4" />
    </parameterset>
    <parameterset type="precomputed">
        <param name="file" value="routing/bike.csv.gz" />
        <param name="routed" value="true" />
    </parameterset>
</module>
```

Parameter sets may be omitted to use their defaults; selected precomputed sets
must supply a nonempty file path. No file is opened for an unselected strategy.
Walking `precomputed` falls back to teleportation for unmatched trips and network
access/egress. Cycling `precomputed` uses the cycling teleportation parameters
for unmatched travel times and distances, including on network bikes. Network
bikes still receive a link sequence. `network` needs no strategy-specific parameter set.

QSim network bikes use seepage and bike-allowed network links. DSim uses the
existing temporary adaptation for ordinary network bikes. Precomputed bikes always
teleport in DSim, even if `routed=true` or the isolated-bike argument is supplied.
Their CSV times/distances remain active. A routed baseline gets missing network
bike paths before final output; a teleported baseline keeps generic routes. Config
export restores the baseline choices and preserves calibration updates.

## Scenario preparation

`ch_cmdp.scenario.RunAdaptConfig` supports:

```text
--walk-type mobis|teleportation|precomputed
--walk-file routing/walk.csv.gz
--bike-type network|teleportation|precomputed
--bike-file routing/bike.csv.gz
--bike-routed true|false
--walk-speed_m_s 1.3
--walk-distance-factor 1.3
--bike-speed_m_s 4.0
--bike-distance-factor 1.4
--walk-v0_m_s 1.430
--walk-k 3.159
--walk-uphill_penalty 0.870
--walk-flat_grade 0.002
--walk-detour_factor 1.311
```

Supplying a file selects `precomputed` unless a type was explicitly given.
`--bike-routed` applies only to `precomputed`. Paths supplied through these options
are interpreted relative to the output config. Omitted settings preserve input
values, rebasing existing CSV references if the output config moves to another
directory. Final simulation configs likewise preserve resolved CSV locations. Existing `--walk-model` and `--routeBikeInNetwork` remain input aliases;
use the new type options for new workflows. Old flat walking config fields remain
readable; new output writes the type and nested parameter sets.

## Fitted MOBIS model

MOBIS applies to walk trips and network-mode walking access/egress. It does not
replace internal PT walking. `new WalkModule(MobisWalkTravelTime.class)` remains
available for programmatic use.

`MobisWalkTravelTime` implements the fitted equation from
`calibration/walking_speed/model.py`, using rounded defaults from the full-MOBIS fit:

```
v0 = 1.430 m/s
k = 3.159
uphill_penalty = 0.870
flat_grade = 0.002
detour_factor = 1.311

D = hypot(destination.x - origin.x, destination.y - origin.y)
L = detour_factor * D
g = (nearestDestinationNode.z - nearestOriginNode.z) / L
v = v0 * exp(-k * max(abs(g) - flat_grade, 0)
             - uphill_penalty * max(g - flat_grade, 0))
t = L / v
```

Distance uses actual endpoint XY coordinates. Endpoint/activity Z is ignored.
Elevation comes only from the nearest network nodes, and grade is divided by
`L`, not the horizontal distance between those nodes or the generic context slope.
Missing node elevations use zero elevation change (fitted flat walking speed).
In this network, node Z values within 0.001 m of zero indicate missing preprocessing
elevation. If either endpoint node has such a value, elevation is ignored for that trip.
Coincident endpoints return zero seconds. The fitted detour factor is applied once
inside this model; the configured teleportation speed/distance factor does not
enter its time expression. Route distance metadata still uses the configured
distance factor. A constructor accepting all five coefficients supports other fits.

The five MOBIS coefficients are stored inside the `mobis` parameter set. The
teleportation parameter set controls ordinary MATSim distance metadata and the
teleportation fallback. It does not enter the MOBIS time equation.

## Custom expression

Implement `WalkTravelTime` and install `new WalkModule(MyWalkTravelTime.class)`
instead of `new WalkModule()` in the configurator. Implementations may use Guice
constructor injection and must be thread-safe. The module creates one shared
implementation per simulation.

```java
public final class MyWalkTravelTime implements WalkTravelTime {
    @Override public double calculate(WalkTravelTimeContext context) {
        // Replace with your expression. The result must be finite nonnegative seconds.
        return context.defaultTravelTime();
    }
}
```

The context contains actual endpoint coordinates, their Euclidean distance,
nearest network nodes, `nodesDistance` and signed `nodesElevationChange`.
Distances/elevations are metres. `hasElevation` is false and elevation change is zero when
elevations are missing, nodes coincide, or the network is empty. Node references
are null only on an empty network. Treat all supplied objects as read-only.
The default implementation avoids all nearest-node queries.

The expression replaces walking duration for whole walk trips and walking access
and egress to network modes. Route distances retain their configured distance factor.
RAPTOR uses its default stop finder, and Rust retains its original native query
path. Their internal access/egress and transfer calculations do not call this model.
No changes are made to their stop searches, timetable data or itinerary caches.

With a custom expression, the legacy `walkConstantTimeToLink` access setting is
changed to `accessEgressModeToLink` so network access/egress actually calls the walk
router instead of returning fixed link times. Other access settings are preserved,
including `none` (no access/egress legs) and the explicit plus-time-constant setting.
With the default implementation, config and network access behavior are unchanged.
Network walking and freespeed-factor walking are not supported by this module.
If `qsim.usingTravelTimeCheckInTeleportation` is enabled, QSim may clamp times that
are faster than the configured teleportation speed. Its default is false; keep it
false when the expression must determine the exact simulated walking duration.
Existing complete plans are not automatically rerouted by installing this module:
the expression applies whenever a walk or access/egress route is calculated.
