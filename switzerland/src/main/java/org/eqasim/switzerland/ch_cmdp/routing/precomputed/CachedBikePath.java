package org.eqasim.switzerland.ch_cmdp.routing.precomputed;

import java.util.ArrayList;
import org.matsim.api.core.v01.Id;
import org.matsim.api.core.v01.network.Link;
import org.matsim.api.core.v01.network.Network;
import org.matsim.api.core.v01.network.Node;
import org.matsim.core.router.util.LeastCostPathCalculator.Path;

/** Compact network-path snapshot: no access/egress, stages, legs, or person/vehicle attributes. */
final class CachedBikePath {
    private final int from, to;
    private final boolean linkQuery;
    private final int[] links;
    private final double time, cost;

    CachedBikePath(int from, int to, boolean linkQuery, Path path) {
        this.from = from; this.to = to; this.linkQuery = linkQuery;
        links = new int[path.links.size()];
        for (int i = 0; i < links.length; i++) links[i] = path.links.get(i).getId().index();
        time = path.travelTime; cost = path.travelCost;
    }

    boolean matches(int from, int to, boolean linkQuery) {
        return this.from == from && this.to == to && this.linkQuery == linkQuery;
    }

    Path restore(Network network, Node fromNode) {
        var restoredLinks = new ArrayList<Link>(links.length);
        var nodes = new ArrayList<Node>(links.length + 1);
        nodes.add(fromNode);
        for (int index : links) {
            Link link = network.getLinks().get(Id.get(index, Link.class));
            restoredLinks.add(link); nodes.add(link.getToNode());
        }
        return new Path(nodes, restoredLinks, time, cost);
    }
}
