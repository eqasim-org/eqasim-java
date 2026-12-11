// Checks shared truck categories, live calibration inputs and equivalent worker cost keys.
package org.eqasim.switzerland.ch_cmdp.routing.trucks;

import static org.junit.Assert.*;
import java.util.List;
import org.eqasim.core.components.routing.MinimumCostKeyProvider;
import org.eqasim.switzerland.ch_cmdp.routing.tolls.*;
import org.junit.Test;
import org.matsim.api.core.v01.*;
import org.matsim.api.core.v01.network.*;
import org.matsim.core.network.NetworkUtils;
import org.matsim.core.router.util.TravelTime;

public class TestSharedTruckLinkData {
    private static Link add(Network network, String id) {
        if (network.getNodes().isEmpty()) {
            NetworkUtils.createAndAddNode(network, Id.createNodeId(0), new Coord(0, 0));
            NetworkUtils.createAndAddNode(network, Id.createNodeId(1), new Coord(1000, 0));
        }
        return NetworkUtils.createAndAddLink(network, Id.createLinkId(id), network.getNodes().get(Id.createNodeId(0)),
                network.getNodes().get(Id.createNodeId(1)), 1000, 10, 1000, 1);
    }

    @Test public void cachedCategoriesPreserveExactCostsWithLiveTimesLengthAndFreespeed() {
        var network = NetworkUtils.createNetwork();
        var types = List.of("motorway", "motorway_link", "trunk", "trunk_link", "primary", "primary_link",
                "secondary", "secondary_link", "tertiary", "tertiary_link", "residential", "unknown");
        for (var type : types) add(network, type).getAttributes().putAttribute("osm:way:highway", type);
        add(network, "absent");
        var elsewhere = add(NetworkUtils.createNetwork(), "outside-snapshot");
        elsewhere.getAttributes().putAttribute("osm:way:highway", "secondary");
        var borders = new borderCrossingLinks(network); var data = new TruckLinkData(network);
        double[] observed = {300}; TravelTime time = (l, t, p, v) -> observed[0];
        var live = new TruckTravelDisutilityFactory(.42, .3, 4711, null, null, borders).createTravelDisutility(time);
        var cached = new TruckTravelDisutilityFactory(.42, .3, 4711, null, null, borders, data).createTravelDisutility(time);
        var person = org.matsim.core.population.PopulationUtils.getFactory().createPerson(Id.createPersonId("driver"));
        for (double speed : new double[]{10, 20, 3}) for (var link : network.getLinks().values()) {
            link.setFreespeed(speed); link.setLength(975.3); observed[0] = 500 / speed;
            assertEquals(live.getLinkMinimumTravelDisutility(link), cached.getLinkMinimumTravelDisutility(link), 0);
            assertEquals(live.getLinkTravelDisutility(link, 900, person, null), cached.getLinkTravelDisutility(link, 900, person, null), 0);
        }
        // Restriction/filtered network copies retain the same ID/category.
        var copy = add(NetworkUtils.createNetwork(), "secondary");
        assertEquals(10, data.roadClassPenalty(copy), 0);
        // New IDs and IDs already registered but outside this network both fall back.
        var late = add(network, "late"); late.getAttributes().putAttribute("osm:way:highway", "tertiary");
        assertEquals(15, data.roadClassPenalty(late), 0);
        assertEquals(10, data.roadClassPenalty(elsewhere), 0);
    }

    @Test public void keysIncludeAllMinimumCostDependenciesButExcludeActualTimeAndNoiseSeed() {
        var network = NetworkUtils.createNetwork(); var link = add(network, "key");
        var borders = new borderCrossingLinks(network); var data = new TruckLinkData(network);
        var a = new TruckTravelDisutilityFactory(.42, .3, 1, null, null, borders, data);
        var b = new TruckTravelDisutilityFactory(.42, .9, 2, null, null, borders, data);
        Object key = MinimumCostKeyProvider.keyOf(a.createTravelDisutility((l, t, p, v) -> 10));
        assertEquals(key, MinimumCostKeyProvider.keyOf(b.createTravelDisutility((l, t, p, v) -> 100)));
        assertNotEquals(key, MinimumCostKeyProvider.keyOf(new TruckTravelDisutilityFactory(.42, 0, 1, null, null, borders, data)
                .createTravelDisutility((l, t, p, v) -> 10)));
        link.getAttributes().putAttribute("ch_border_crossing", true);
        var otherBorders = new borderCrossingLinks(network);
        assertNotEquals(key, MinimumCostKeyProvider.keyOf(new TruckTravelDisutilityFactory(.42, .3, 1, null, null, otherBorders, data)
                .createTravelDisutility((l, t, p, v) -> 10)));
        var car = new org.eqasim.core.components.travel_disutility.EqasimTravelDisutilityFactory((l, p, t, c) -> 0, .42);
        var first = new EqasimTollsTravelDisutilityFactory(car, null, null, borders);
        var second = new EqasimTollsTravelDisutilityFactory(car, null, null, otherBorders);
        assertNotEquals(MinimumCostKeyProvider.keyOf(first.createTravelDisutility((l, t, p, v) -> 10)),
                MinimumCostKeyProvider.keyOf(second.createTravelDisutility((l, t, p, v) -> 10)));
    }
}
