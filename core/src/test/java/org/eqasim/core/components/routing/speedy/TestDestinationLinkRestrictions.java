package org.eqasim.core.components.routing.speedy;

import java.util.List;
import java.util.Set;

import org.junit.Test;
import org.matsim.api.core.v01.Coord;
import org.matsim.api.core.v01.Id;
import org.matsim.api.core.v01.network.Link;
import org.matsim.api.core.v01.network.Network;
import org.matsim.api.core.v01.network.Node;
import org.matsim.api.core.v01.population.Person;
import org.matsim.core.network.NetworkUtils;
import org.matsim.core.router.util.LeastCostPathCalculator;
import org.matsim.core.router.util.TravelDisutility;
import org.matsim.core.router.util.TravelTime;
import org.matsim.vehicles.Vehicle;

import static org.junit.Assert.*;

public class TestDestinationLinkRestrictions {
    private static final TravelDisutility COST = new TravelDisutility() {
        public double getLinkTravelDisutility(Link link, double time, Person person, Vehicle vehicle) {
            return link.getLength();
        }
        public double getLinkMinimumTravelDisutility(Link link) { return link.getLength(); }
    };

    @Test public void forbiddenFinalUturnUsesLegalAlternative() {
        Network n = border(true, true);
        var path = route(router(n), n, "start", "entry");
        assertEquals(List.of("alternative1", "alternative2"), ids(path));
        assertEquals(20, path.travelCost, 0);
    }

    @Test public void noLegalFinalApproachReturnsNullAndNodeQueriesStillWork() {
        Network n = border(true, false);
        var router = router(n);
        assertNull(route(router, n, "start", "entry"));
        // A node query does not imply entering the activity link afterwards.
        assertEquals(List.of("reverse"), ids(router.calcLeastCostPath(
                n.getNodes().get(Id.createNodeId("B")), n.getNodes().get(Id.createNodeId("C")), 0, null, null)));
        assertNull(route(router, n, "start", "entry"));
    }

    @Test public void adjacentRestrictedStartAndDestinationCannotUseEmptyPath() {
        Network n = border(true, true);
        assertNull(route(router(n), n, "reverse", "entry"));
    }

    @Test public void unrestrictedFinalTurnKeepsTheShortestPath() {
        Network n = border(false, true);
        var path = route(router(n), n, "start", "entry");
        assertEquals(List.of("reverse"), ids(path));
        assertEquals(1, path.travelCost, 0);
    }

    @Test public void multiLinkRestrictionIncludesDestinationLink() {
        Network n = NetworkUtils.createNetwork();
        Node a = node(n, "A", 0, 0), b = node(n, "B", 1, 0), c = node(n, "C", 2, 0);
        Node d = node(n, "D", 3, 0), x = node(n, "X", 1, 1);
        Link start = link(n, "start", a, b, 1), via = link(n, "via", b, c, 1);
        Link destination = link(n, "destination", c, d, 1);
        link(n, "alternative1", b, x, 10); link(n, "alternative2", x, c, 10);
        link(n, "return", d, a, 1);
        NetworkUtils.addDisallowedNextLinks(start, "car", List.of(via.getId(), destination.getId()));
        var dijkstra = new SpeedyDijkstra(SpeedyGraphBuilder.build(n, "car"),
                (link, time, person, vehicle) -> link.getLength(), COST);
        for (var calculator : List.of(router(n), dijkstra)) {
            assertEquals(List.of("alternative1", "alternative2"), ids(route(calculator, n, "start", "destination")));
        }
    }

    @Test public void existingRestrictionsInsideTheRouteRemainEffective() {
        Network n = border(false, true);
        NetworkUtils.addDisallowedNextLinks(n.getLinks().get(Id.createLinkId("start")), "car",
                List.of(Id.createLinkId("reverse")));
        assertEquals(List.of("alternative1", "alternative2"), ids(route(router(n), n, "start", "entry")));
    }

    @Test public void overlappingRestrictionsRemainEffectiveForEveryNetworkMode() {
        for (String mode : List.of("car", "car_passenger", "truck", "bike")) {
            Network n = NetworkUtils.createNetwork();
            Node a = node(n, "A", 0, 0), b = node(n, "B", 1, 0), c = node(n, "C", 2, 0);
            Node d = node(n, "D", 3, 0), x = node(n, "X", 1, 1);
            Link start = link(n, "2964651", a, b, 1), via = link(n, "2250496", b, c, 1);
            Link destination = link(n, "2250494", c, d, 1), reverse = link(n, "2250495", c, b, 1);
            link(n, "alternative1", b, x, 10); link(n, "alternative2", x, c, 10); link(n, "return", d, a, 1);
            n.getLinks().values().forEach(link -> link.setAllowedModes(Set.of(mode)));
            NetworkUtils.addDisallowedNextLinks(start, mode, List.of(via.getId(), destination.getId()));
            NetworkUtils.addDisallowedNextLinks(via, mode, List.of(reverse.getId()));
            assertEquals(mode, List.of("alternative1", "alternative2"), ids(route(router(n), n, "2964651", "2250494")));
        }
    }

    @Test public void landmarkDistancesKeepSeparateApproachesAndBoundIsInclusive() {
        Network n = NetworkUtils.createNetwork();
        Node l = node(n, "landmark", 0, 0), a = node(n, "bound-a", -10, 10), b = node(n, "bound-b", 0, 10);
        Node c = node(n, "bound-c", 10, 10), d = node(n, "bound-d", 20, 10);
        link(n, "la", l, a, 20);
        Link start = link(n, "ab", a, b, 10), via = link(n, "bc", b, c, 10);
        Link allowed = link(n, "cd", c, d, 10), banned = link(n, "cl", c, l, 15);
        link(n, "dl", d, l, 100);
        // The unrestricted approach is more expensive from L and cheaper towards L.
        link(n, "lc", l, c, 50);
        NetworkUtils.addDisallowedNextLinks(via, "car", List.of(banned.getId()));
        var graph = SpeedyGraphBuilder.build(n, "car");
        var data = new SpeedyALTData(graph, 1, COST);
        int junction = graph.getNodeIndex(c), restricted = graph.getStartNodeIndex(via);
        assertEquals(50, data.getTravelCostFromLandmark(junction, 0), 0);
        assertEquals(40, data.getTravelCostFromLandmark(restricted, 0), 0);
        assertEquals(15, data.getTravelCostToLandmark(junction, 0), 0);
        assertEquals(110, data.getTravelCostToLandmark(restricted, 0), 0);
        double[] from = new double[1], to = new double[1];
        assertTrue(data.prepareDestination(junction, allowed, from, to));
        assertEquals(10, data.estimate(graph.getNodeIndex(b), from, to), 0);
        assertTrue(data.prepareDestination(junction, banned, from, to));
        assertEquals(50, from[0], 0);
        assertEquals(15, to[0], 0);
        TravelTime time = (link, t, person, vehicle) -> link.getLength();
        for (SpeedyALT router : List.of(new SpeedyALT(data, time, COST), new SpeedyDijkstra(graph, time, COST))) {
            assertNull(router.calcLeastCostPath(start, allowed, 0, null, null, 9));
            assertEquals(10, router.calcLeastCostPath(start, allowed, 0, null, null, 10).travelCost, 0);
            assertEquals(10, router.calcLeastCostPath(start, allowed, 0, null, null, 20).travelCost, 0);
            assertNull(router.calcLeastCostPath(start, banned, 0, null, null, 169));
            assertEquals(List.of("bc", "cd", "dl", "lc"), ids(router.calcLeastCostPath(start, banned, 0, null, null, 170)));
            assertNull(router.calcLeastCostPath(via, banned, 0, null, null, 0));
            assertTrue(router.calcLeastCostPath(via, allowed, 0, null, null, 0).links.isEmpty());
            assertEquals(10, router.calcLeastCostPath(b, c, 0, null, null).travelCost, 0);
        }
    }

    @Test public void unrestrictedBoundUsesActualCostDespiteLandmarkRoundoff() {
        Network n = NetworkUtils.createNetwork();
        Node a = node(n, "round-a", 0, 0), b = node(n, "round-b", 1, 0);
        Node c = node(n, "round-c", 2, 0), d = node(n, "round-d", 3, 0);
        Link start = link(n, "round-start", a, b, 100_000);
        Link via = link(n, "round-via", b, c, 0.1);
        Link target = link(n, "round-end", c, d, 1);
        assertTrue(start.getLength() + via.getLength() - start.getLength() > via.getLength());
        TravelTime time = (l, t, p, v) -> l.getLength();
        var graph = SpeedyGraphBuilder.build(n, "car");
        for (var calculator : List.of(new SpeedyALT(new SpeedyALTData(graph, 1, COST), time, COST),
                new SpeedyDijkstra(graph, time, COST))) {
            assertNull(calculator.calcLeastCostPath(start, target, 0, null, null, Math.nextDown(0.1)));
            assertEquals(List.of(via), calculator.calcLeastCostPath(start, target, 0, null, null, 0.1).links);
            assertNull(calculator.calcLeastCostPath(start, via, 0, null, null, -1));
            assertThrows(IllegalArgumentException.class,
                    () -> calculator.calcLeastCostPath(start, target, 0, null, null, Double.NaN));
        }
    }

    @Test public void disconnectedTargetDoesNotExpandInfinitePriorityStates() {
        Network n = NetworkUtils.createNetwork();
        Node a = node(n, "island-a", 0, 0), b = node(n, "island-b", 1, 0);
        Node c = node(n, "island-c", 2, 0), d = node(n, "island-d", 3, 0), x = node(n, "island-x", 4, 0);
        Link start = link(n, "ab", a, b, 1), via = link(n, "bc", b, c, 1), target = link(n, "dx", d, x, 1);
        link(n, "cb", c, b, 1);
        var calculator = new MemoryEfficientSpeedyALTFactory().createPathCalculator(n, COST,
                (l, t, p, v) -> { throw new AssertionError("No edge should be explored"); });
        assertNull(calculator.calcLeastCostPath(start, target, 0, null, null, 100));
        assertTrue(calculator.calcLeastCostPath(start, via, 0, null, null, 0).links.isEmpty());
    }

    @Test public void restrictedGridMatchesDijkstraForAllLinkPairs() {
        Network n = TestMemoryEfficientSpeedyALT.grid(5, true, 741);
        var graph = SpeedyGraphBuilder.build(n, "car");
        var scaledCost = new TravelDisutility() {
            public double getLinkTravelDisutility(Link l, double t, Person p, Vehicle v) { return l.getLength() * 0.162; }
            public double getLinkMinimumTravelDisutility(Link l) { return l.getLength() * 0.142; }
        };
        var router = new MemoryEfficientSpeedyALTFactory(16).createPathCalculator(n, scaledCost,
                (link, time, person, vehicle) -> 12);
        var zeroHeuristic = new SpeedyDijkstra(graph, (link, t, p, v) -> 12, scaledCost);
        for (Link first : n.getLinks().values()) for (Link last : n.getLinks().values()) {
            // A zero-heuristic search independently checks goal handling and
            // optimality, including alternative colored approaches to a link.
            double expected = dijkstra(graph, first, last) * 0.162;
            var actual = router.calcLeastCostPath(first, last, 0, null, null);
            var reference = zeroHeuristic.calcLeastCostPath(first, last, 0, null, null);
            if (Double.isInfinite(expected)) {
                assertNull(actual);
                assertNull(reference);
            }
            else {
                assertNotNull(actual);
                assertNotNull(reference);
                assertEquals(expected, reference.travelCost, 1e-8);
                assertTrue(legal(first, last, reference));
                assertEquals(first.getId() + " -> " + last.getId(), expected, actual.travelCost, 1e-8);
                assertTrue(legal(first, last, actual));
                var bounded = router.calcLeastCostPath(first, last, 0, null, null, actual.travelCost);
                assertNotNull(bounded);
                assertEquals(actual.travelCost, bounded.travelCost, 0);
                assertTrue(legal(first, last, bounded));
                assertNull(router.calcLeastCostPath(first, last, 0, null, null, Math.nextDown(actual.travelCost)));
            }
        }
    }

    static boolean legal(Link first, Link last, LeastCostPathCalculator.Path path) {
        var route = new java.util.ArrayList<Link>();
        route.add(first); route.addAll(path.links); route.add(last);
        for (int i = 0; i < route.size(); i++) {
            if (i > 0 && !route.get(i - 1).getToNode().equals(route.get(i).getFromNode())) return false;
            var restrictions = NetworkUtils.getDisallowedNextLinks(route.get(i));
            if (restrictions == null) continue;
            for (var sequence : restrictions.getDisallowedLinkSequences("car")) {
                if (i + sequence.size() >= route.size()) continue;
                boolean matches = true;
                for (int j = 0; j < sequence.size(); j++)
                    matches &= sequence.get(j).equals(route.get(i + j + 1).getId());
                if (matches) return false;
            }
        }
        return true;
    }

    private static double dijkstra(SpeedyGraph graph, Link first, Link last) {
        return dijkstra(graph, graph.getStartNodeIndex(first), last);
    }

    static double dijkstra(SpeedyGraph graph, int start, Link last) {
        record Entry(int node, double cost) {}
        var queue = new java.util.PriorityQueue<Entry>(java.util.Comparator.comparingDouble(Entry::cost));
        double[] best = new double[graph.nodeCount];
        java.util.Arrays.fill(best, Double.POSITIVE_INFINITY);
        best[start] = 0;
        queue.add(new Entry(start, 0));
        var edges = graph.getOutLinkIterator();
        while (!queue.isEmpty()) {
            var current = queue.remove();
            if (current.cost() != best[current.node()]) continue;
            edges.reset(current.node());
            while (edges.next()) {
                Link link = graph.getLink(edges.getLinkIndex());
                // Accept only an actual outgoing edge into the destination.
                if (link.getId().equals(last.getId())) return current.cost();
                int next = edges.getToNodeIndex();
                double cost = current.cost() + link.getLength();
                if (cost < best[next]) {
                    best[next] = cost;
                    queue.add(new Entry(next, cost));
                }
            }
        }
        return Double.POSITIVE_INFINITY;
    }

    private static Network border(boolean restricted, boolean alternative) {
        Network n = NetworkUtils.createNetwork();
        Node a = node(n, "A", -1, 0), b = node(n, "B", 0, 0), c = node(n, "C", 1, 0);
        link(n, "start", a, b, 1);
        Link reverse = link(n, "reverse", b, c, 1), entry = link(n, "entry", c, b, 1);
        link(n, "return", b, a, 1);
        if (alternative) {
            Node d = node(n, "D", 0, 1);
            link(n, "alternative1", b, d, 10); link(n, "alternative2", d, c, 10);
        }
        if (restricted) NetworkUtils.addDisallowedNextLinks(reverse, "car", List.of(entry.getId()));
        return n;
    }

    private static LeastCostPathCalculator router(Network n) {
        return new MemoryEfficientSpeedyALTFactory(4).createPathCalculator(n, COST,
                (link, time, person, vehicle) -> link.getLength());
    }
    private static LeastCostPathCalculator.Path route(LeastCostPathCalculator router, Network n, String from, String to) {
        return router.calcLeastCostPath(n.getLinks().get(Id.createLinkId(from)),
                n.getLinks().get(Id.createLinkId(to)), 0, null, null);
    }
    private static List<String> ids(LeastCostPathCalculator.Path path) {
        assertNotNull(path);
        return path.links.stream().map(link -> link.getId().toString()).toList();
    }
    private static Node node(Network n, String id, double x, double y) {
        Node node = n.getFactory().createNode(Id.createNodeId(id), new Coord(x, y)); n.addNode(node); return node;
    }
    private static Link link(Network n, String id, Node from, Node to, double length) {
        Link link = n.getFactory().createLink(Id.createLinkId(id), from, to);
        link.setLength(length); link.setFreespeed(1); link.setCapacity(1000); link.setNumberOfLanes(1);
        link.setAllowedModes(Set.of("car")); n.addLink(link); return link;
    }
}
