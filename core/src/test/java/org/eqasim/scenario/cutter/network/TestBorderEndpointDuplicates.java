package org.eqasim.scenario.cutter.network;

import static org.junit.Assert.*;
import java.util.List;
import java.util.Set;
import org.eqasim.core.scenario.cutter.network.BorderEndpointDuplicator;
import org.junit.Test;
import org.matsim.api.core.v01.Coord;
import org.matsim.api.core.v01.Id;
import org.matsim.api.core.v01.network.Link;
import org.matsim.api.core.v01.network.Network;
import org.matsim.core.network.NetworkUtils;
import org.matsim.core.network.algorithms.TransportModeNetworkFilter;
import org.matsim.core.network.turnRestrictions.DisallowedNextLinksUtils;
import org.matsim.core.router.costcalculators.OnlyTimeDependentTravelDisutility;
import org.matsim.core.router.speedy.SpeedyALTFactory;
import org.matsim.core.trafficmonitoring.FreeSpeedTravelTime;

public class TestBorderEndpointDuplicates {
    private static final String IN = "borderEndpoint:in:original:123:part";
    private static final String OUT = "borderEndpoint:out:original:456:part";
    private final Network network = NetworkUtils.createNetwork();

    private Link link(String id, String from, String to, String... modes) {
        var link = NetworkUtils.createAndAddLink(network, Id.createLinkId(id), network.getNodes().get(Id.createNodeId(from)),
                network.getNodes().get(Id.createNodeId(to)), 100, 10, 2000, 2);
        link.setAllowedModes(Set.of(modes)); return link;
    }
    private void fixture() {
        int x = 0;
        for (String id : List.of("entry", "a", "b", "exit"))
            NetworkUtils.createAndAddNode(network, Id.createNodeId(id), new Coord(x++ * 100, 0));
        link(IN, "entry", "a", "car").getAttributes().putAttribute("borderEndpoint", "true");
        link("ab", "a", "b", "car", "bike"); link("ba", "b", "a", "car", "bike");
        link(OUT, "b", "exit", "car").getAttributes().putAttribute("borderEndpoint", "true");
    }

    @Test public void duplicatesReverseEndpointsCopyAttributesAndPreserveOriginals() {
        fixture(); var original = network.getLinks().get(Id.createLinkId(IN));
        original.getAttributes().putAttribute("custom", "keep me");
        original.getAttributes().putAttribute("speedFactor", 0.75);
        NetworkUtils.getOrCreateDisallowedNextLinks(original).addDisallowedLinkSequence("car", List.of(Id.createLinkId("ab")));
        assertEquals(2, BorderEndpointDuplicator.run(network));
        var reverse = network.getLinks().get(Id.createLinkId("duplicate:" + IN));
        assertSame(original.getToNode(), reverse.getFromNode()); assertSame(original.getFromNode(), reverse.getToNode());
        assertEquals(original.getLength(), reverse.getLength(), 0); assertEquals(2, reverse.getNumberOfLanes(), 0);
        assertEquals(Set.of("car"), reverse.getAllowedModes()); assertEquals(1, reverse.getFreespeed(), 0);
        assertEquals(1, reverse.getCapacity(), 0); assertEquals("keep me", reverse.getAttributes().getAttribute("custom"));
        assertEquals(0.75, reverse.getAttributes().getAttribute("speedFactor"));
        assertEquals("true", reverse.getAttributes().getAttribute("borderEndpoint"));
        assertNull(NetworkUtils.getDisallowedNextLinks(reverse));
        assertEquals(List.of(List.of(Id.createLinkId("ab"))), NetworkUtils.getDisallowedNextLinks(original).getDisallowedLinkSequences("car"));
        assertEquals(10, original.getFreespeed(), 0); assertEquals(2000, original.getCapacity(), 0);
        assertEquals(0, BorderEndpointDuplicator.run(network)); assertEquals(6, network.getLinks().size());
        assertTrue(DisallowedNextLinksUtils.isValid(network));
    }

    @Test public void standardConnectivityAndRoutingWorkWithoutSpecialModule() {
        fixture(); BorderEndpointDuplicator.run(network);
        var car = NetworkUtils.createNetwork(); new TransportModeNetworkFilter(network).filter(car, Set.of("car"));
        var ids = Set.copyOf(car.getLinks().keySet()); NetworkUtils.cleanNetwork(car, Set.of("car"));
        assertEquals(ids, car.getLinks().keySet());
        var time = new FreeSpeedTravelTime();
        var router = new SpeedyALTFactory().createPathCalculator(car, new OnlyTimeDependentTravelDisutility(time), time);
        var in = car.getLinks().get(Id.createLinkId(IN)); var out = car.getLinks().get(Id.createLinkId(OUT));
        assertNotNull(router.calcLeastCostPath(in, out, 0, null, null));
        assertNotNull(router.calcLeastCostPath(out, in, 0, null, null));
        assertEquals(Set.of("car", "bike"), network.getLinks().get(Id.createLinkId("ab")).getAllowedModes());
    }

    @Test public void conflictingDuplicateIdFailsBeforeAddingAnyLinks() {
        fixture(); link("duplicate:" + OUT, "a", "b", "car");
        var ids = Set.copyOf(network.getLinks().keySet());
        var error = assertThrows(IllegalStateException.class, () -> BorderEndpointDuplicator.run(network));
        assertTrue(error.getMessage(), error.getMessage().contains("duplicate:" + OUT));
        assertEquals(ids, network.getLinks().keySet());
    }

    @Test public void capacityIsOneVehiclePerHourForNonstandardCapacityPeriods() {
        fixture(); network.setCapacityPeriod(7200); BorderEndpointDuplicator.run(network);
        assertEquals(2, network.getLinks().get(Id.createLinkId("duplicate:" + IN)).getCapacity(), 0);
    }
}
