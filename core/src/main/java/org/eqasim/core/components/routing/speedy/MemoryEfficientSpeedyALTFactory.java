/* Adapted from MATSim 2026.0-2025w33, https://github.com/matsim-org/matsim-libs.
 * Original authors: Marcel Rieser / Simunto (and contributors named below).
 * Modified for Eqasim on 2026-10-15: compact storage and bounded preprocessing.
 * Distributed under the GNU GPL v2 or later, without warranty; see /LICENSE.
 */
package org.eqasim.core.components.routing.speedy;

import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.matsim.api.core.v01.network.Network;
import org.matsim.core.router.util.LeastCostPathCalculator;
import org.matsim.core.router.util.LeastCostPathCalculatorFactory;
import org.matsim.core.router.util.TravelDisutility;
import org.matsim.core.router.util.TravelTime;
import org.eqasim.core.components.routing.MinimumCostKeyProvider;

/**
 * SpeedyALT with compact storage and conservative bounds for turn-restricted destinations.
 * One factory per injector; graph/landmarks are shared, search workspaces are not.
 * Topology and minimum link costs must remain stable for the factory's lifetime,
 * as with the original factory. Actual time-dependent costs remain live.
 *
 * @author mrieser / Simunto (original SpeedyALTFactory)
 */
public final class MemoryEfficientSpeedyALTFactory implements LeastCostPathCalculatorFactory {
    private final int landmarksCount;
    private final Map<Network, PreparedGraph> graphs = new IdentityHashMap<>();

    public MemoryEfficientSpeedyALTFactory() { this(16); }

    /** Alternate counts are useful for benchmarking; normal simulation routing keeps 16. */
    public MemoryEfficientSpeedyALTFactory(int landmarksCount) {
        if (landmarksCount < 1) throw new IllegalArgumentException("Landmark count must be positive");
        this.landmarksCount = landmarksCount;
    }

    private static final class PreparedGraph {
        final SpeedyGraph graph;
        final List<SpeedyALTData> landmarks = new ArrayList<>();
        final Map<Object, SpeedyALTData> minimumCostKeys = new HashMap<>();
        PreparedGraph(Network network) { graph = SpeedyGraphBuilder.build(network, null); }
    }

    // Atomic publication also prevents concurrent duplicate graph/preprocessing
    // allocations. Searches themselves run independently without this lock.
    @Override
    public LeastCostPathCalculator createPathCalculator(Network network,
            TravelDisutility travelCosts, TravelTime travelTimes) {
        SpeedyALTData matching = prepare(network, travelCosts);
        // Only shared preprocessing needs publication under the lock. Every worker
        // owns its mutable queue/workspace; allocating it does not block other workers.
        return new SpeedyALT(matching, travelTimes, travelCosts);
    }

    private synchronized SpeedyALTData prepare(Network network, TravelDisutility travelCosts) {
        PreparedGraph prepared = graphs.computeIfAbsent(network, PreparedGraph::new);
        Object key = MinimumCostKeyProvider.keyOf(travelCosts);
        SpeedyALTData matching = key == null ? null : prepared.minimumCostKeys.get(key);
        if (matching == null) {
            // Unknown/custom formulas retain the exact full comparison. A new known
            // formula is checked once, then only its small immutable key is retained.
            for (var data : prepared.landmarks) {
                if (data.hasSameMinimumCosts(travelCosts)) { matching = data; break; }
            }
            if (matching == null) {
                // Preserve the original count (small networks may repeat landmarks).
                matching = new SpeedyALTData(prepared.graph,
                        Math.min(landmarksCount, prepared.graph.legacyNodeSlots), travelCosts);
                prepared.landmarks.add(matching);
            }
            if (key != null) prepared.minimumCostKeys.put(key, matching);
        }
        return matching;
    }

    /** Diagnostics without exposing mutable graphs or preprocessing tables. */
    public synchronized List<Statistics> getStatistics() {
        return graphs.values().stream().map(p -> new Statistics(p.graph.legacyNodeSlots,
                p.graph.nodeCount, p.graph.linkCount, p.landmarks.size(),
                p.landmarks.stream().mapToLong(SpeedyALTData::landmarkBytes).sum(),
                p.landmarks.stream().mapToLong(SpeedyALTData::uncompressedLandmarkBytes).sum(),
                Math.min(landmarksCount, p.graph.legacyNodeSlots))).toList();
    }

    public record Statistics(int legacyNodeSlots, int routingNodes, int routingLinks, int landmarkSets,
            long landmarkBytes, long uncompressedLandmarkBytes, int landmarksPerSet) { }
}
