package org.eqasim.core.components.routing.speedy;

import org.matsim.core.router.util.TravelDisutility;
import org.matsim.core.router.util.TravelTime;

/**
 * Compact Dijkstra for Eqasim. With zero landmarks the queue key is exactly the
 * cost from the origin. Sharing the search with ALT keeps the arrival-state
 * check, inclusive cost bound and link-to-link path convention identical.
 */
public final class SpeedyDijkstra extends SpeedyALT {
    public SpeedyDijkstra(SpeedyGraph graph, TravelTime travelTime, TravelDisutility travelCost) {
        super(new SpeedyALTData(graph, 0, travelCost), travelTime, travelCost);
    }
}
