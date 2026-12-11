// Shares fixed highway categories across truck routers while keeping link length/freespeed live.
package org.eqasim.switzerland.ch_cmdp.routing.trucks;

import com.google.inject.Inject;
import com.google.inject.Singleton;
import org.matsim.api.core.v01.Id;
import org.matsim.api.core.v01.network.Link;
import org.matsim.api.core.v01.network.Network;

/** One byte per registered link ID. Highway categories are fixed after scenario preprocessing. */
@Singleton
public final class TruckLinkData {
    private final byte[] categories;

    @Inject public TruckLinkData(Network network) {
        categories = new byte[Id.getNumberOfIds(Link.class)];
        for (Link link : network.getLinks().values()) categories[link.getId().index()] = category(link);
    }

    double roadClassPenalty(Link link) {
        int index = link.getId().index();
        byte category = index < categories.length ? categories[index] : 0;
        // IDs absent from this snapshot retain the original attribute lookup.
        return penalty(link, category == 0 ? category(link) : category);
    }

    static byte category(Link link) {
        Object highway = link.getAttributes().getAttribute("osm:way:highway");
        return switch (highway == null ? "" : highway.toString()) {
            case "motorway", "motorway_link", "trunk", "trunk_link", "primary", "primary_link" -> 1;
            case "secondary", "secondary_link" -> 2;
            case "tertiary", "tertiary_link" -> 3;
            default -> 4;
        };
    }

    static double penalty(Link link, byte category) {
        double fraction = switch (category) {
            case 1 -> 0.0;
            case 2 -> 0.10;
            case 3 -> 0.15;
            default -> 0.20;
        };
        // Preserve the original double operations; no cached time can go stale on calibration.
        return fraction == 0 ? 0 : fraction * link.getLength() / link.getFreespeed();
    }
}
