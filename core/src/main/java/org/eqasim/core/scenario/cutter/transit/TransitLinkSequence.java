package org.eqasim.core.scenario.cutter.transit;

import java.util.ArrayList;
import java.util.List;

import org.matsim.api.core.v01.Id;
import org.matsim.api.core.v01.network.Link;
import org.matsim.core.population.routes.LinkNetworkRouteFactory;
import org.matsim.core.population.routes.NetworkRoute;
import org.matsim.pt.transitSchedule.api.TransitRoute;

/** A stop range located on the original vehicle path, including both endpoint links. */
public final class TransitLinkSequence {
    private TransitLinkSequence() { }

    public static List<Id<Link>> between(TransitRoute service, int firstStop, int lastStop) {
        NetworkRoute route = service.getRoute();
        var stops = service.getStops();
        var links = new ArrayList<Id<Link>>(route.getLinkIds().size() + 2);
        links.add(route.getStartLinkId());
        links.addAll(route.getLinkIds());
        links.add(route.getEndLinkId());

        // Match the prefix too. On a loop the first retained stop may be on a later pass.
        int cursor = 0, first = -1;
        for (int i = 0; i <= lastStop; i++) {
            var facility = stops.get(i).getStopFacility();
            // Different platforms can share a single traversal. Visiting the same
            // facility again requires a new occurrence of its link.
            if (i > 0 && stops.get(i - 1).getStopFacility().getId().equals(facility.getId())) {
                cursor++;
            }
            while (cursor < links.size() && !links.get(cursor).equals(facility.getLinkId())) {
                cursor++;
            }
            if (cursor == links.size()) {
                throw new IllegalArgumentException("Cannot match stop " + i + " (" + facility.getId()
                        + ") to link " + facility.getLinkId() + " in order on route " + service.getId());
            }
            if (i == firstStop) first = cursor;
        }
        // A loop may return to its terminus link without intervening scheduled stops.
        if (lastStop == stops.size() - 1 && links.get(cursor).equals(route.getEndLinkId())) {
            cursor = links.size() - 1;
        }
        return links.subList(first, cursor + 1);
    }

    static NetworkRoute clip(TransitRoute service, int firstStop, int lastStop) {
        var links = between(service, firstStop, lastStop);
        var clipped = (NetworkRoute) new LinkNetworkRouteFactory().createRoute(links.getFirst(), links.getLast());
        clipped.setLinkIds(links.getFirst(), links.size() == 1 ? List.of() : links.subList(1, links.size() - 1),
                links.getLast());
        return clipped;
    }
}
