<!-- Explains shared road-router preprocessing and the correctness contract for custom costs. -->
# Shared road-router preprocessing

The optimized SpeedyALT factory shares its graph and landmark tables across workers.
Every router still owns its search queue, visited labels and path reconstruction state.
Creating workers does not copy or rebuild the shared graph.

Previously, new cost objects triggered a full comparison of minimum costs on every
routing link, even when they represented the same formula. `MinimumCostKeyProvider`
allows known formulas to describe their equivalence with a small immutable key.
Repeated worker construction then uses a map lookup. The first occurrence of a key
still uses the exact comparison, allowing different definitions with identical bounds
to share an existing table. Unknown custom costs retain the full comparison.

Keys include all inputs affecting `getLinkMinimumTravelDisutility`, including the
border-index identity and the truck category snapshot. Actual observed times,
person-dependent penalties and monetary tolls remain live and are not cached.
Custom subclasses of the car/bike/wrapper implementations do not inherit a key that
could incorrectly describe their overridden formula.

Border membership uses a private, read-only bitset indexed by typed MATSim link ID.
Truck highway categories use a shared byte array built after scenario preprocessing.
The category array stores no travel times: length and freespeed are read on every
evaluation, preserving changes made by freespeed calibration. Unknown link IDs use
the ordinary attribute lookup. Manual truck factory constructors without a category
snapshot also retain the ordinary lookup.

As before, ALT assumes network topology and the inputs used to build admissible
landmarks remain suitable for the lifetime of that preprocessing. A key describes
an equivalent formula; it is not a mechanism for detecting arbitrary network edits.
Custom applications changing topology or invalidating lower bounds must rebuild
their routing preprocessing. Highway categories must remain fixed after the shared
truck snapshot is constructed.

Only shared preprocessing is synchronized. Mutable per-worker search storage is
allocated outside that lock. MATSim's worker-algorithm creation order is unchanged;
the expensive redundant checks inside that creation have been removed.
