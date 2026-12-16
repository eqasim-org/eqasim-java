package org.eqasim.switzerland.ch_cmdp.routing.precomputed;

import java.util.AbstractList;
import java.util.RandomAccess;
import org.matsim.api.core.v01.Id;
import org.matsim.api.core.v01.network.Link;
import org.matsim.core.population.routes.NetworkRoute;
import org.matsim.core.router.util.LeastCostPathCalculator.Path;

/** Immutable ID view. MATSim copies these IDs into each fresh route, without rebuilding links or nodes. */
final class CachedBikePath extends AbstractList<Id<Link>> implements RandomAccess {
    private final int from, to;
    private final boolean linkQuery;
    private final int[] links;
    private final float cost;

    CachedBikePath(int from, int to, boolean linkQuery, Path path) {
        this.from = from;
        this.to = to;
        this.linkQuery = linkQuery;
        links = new int[path.links.size()];
        for (int i = 0; i < links.length; i++) links[i] = path.links.get(i).getId().index();
        cost = (float) path.travelCost;
    }

    boolean matches(int from, int to, boolean linkQuery) {
        return this.from == from && this.to == to && this.linkQuery == linkQuery;
    }

    @Override public int size() { return links.length; }
    @Override public Id<Link> get(int index) { return Id.get(links[index], Link.class); }

    void apply(NetworkRoute route) {
        route.setLinkIds(route.getStartLinkId(), this, route.getEndLinkId());
        route.setTravelCost(cost);
    }
}
