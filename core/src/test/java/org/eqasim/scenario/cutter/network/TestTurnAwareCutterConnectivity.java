package org.eqasim.scenario.cutter.network;

import static org.junit.Assert.*;

import java.util.List;
import java.util.Set;

import org.eqasim.core.scenario.cutter.extent.LinkRegionClassifier;
import org.eqasim.core.scenario.cutter.extent.ScenarioExtent;
import org.eqasim.core.scenario.cutter.network.MinimumNetworkFinder;
import org.eqasim.core.scenario.cutter.network.NetworkCutter;
import org.eqasim.core.scenario.cutter.network.RoadNetwork;
import org.junit.Test;
import org.matsim.api.core.v01.Coord;
import org.matsim.api.core.v01.Id;
import org.matsim.api.core.v01.Scenario;
import org.matsim.api.core.v01.network.Link;
import org.matsim.core.config.ConfigUtils;
import org.matsim.core.network.NetworkUtils;
import org.matsim.core.network.turnRestrictions.DisallowedNextLinksUtils;
import org.matsim.core.router.costcalculators.OnlyTimeDependentTravelDisutility;
import org.matsim.core.router.speedy.SpeedyALTFactory;
import org.matsim.core.scenario.ScenarioUtils;
import org.matsim.core.trafficmonitoring.FreeSpeedTravelTime;

public class TestTurnAwareCutterConnectivity {
    private static final String IN = "borderEndpoint:in:original:with:colons";
    private static final String OUT = "borderEndpoint:out:original:with:colons";
    private final Scenario scenario = ScenarioUtils.createScenario(ConfigUtils.createConfig());
    private final ScenarioExtent extent = new ScenarioExtent() {
        public boolean isInside(Coord c) { return c.getX() <= 200; }
        public List<Coord> computeEuclideanIntersections(Coord a, Coord b) { return List.of(); }
        public Coord getInteriorPoint() { return new Coord(150, 0); }
    };

    private void node(String id, double x, double y) {
        var n = scenario.getNetwork();
        n.addNode(n.getFactory().createNode(Id.createNodeId(id), new Coord(x, y)));
    }

    private Link link(String id, String from, String to, String... modes) {
        var n = scenario.getNetwork();
        var link = n.getFactory().createLink(Id.createLinkId(id), n.getNodes().get(Id.createNodeId(from)),
                n.getNodes().get(Id.createNodeId(to)));
        link.setLength(100); link.setFreespeed(10); link.setCapacity(2000); link.setNumberOfLanes(1);
        link.setAllowedModes(Set.of(modes)); n.addLink(link); return link;
    }

    private Link get(String id) { return scenario.getNetwork().getLinks().get(Id.createLinkId(id)); }

    private void ban(String from, String mode, String... next) {
        NetworkUtils.getOrCreateDisallowedNextLinks(get(from)).addDisallowedLinkSequence(mode,
                java.util.Arrays.stream(next).map(Id::createLinkId).toList());
    }

    private void core() {
        node("a", 100, 0); node("b", 200, 0); node("c", 150, 100);
        for (String[] pair : List.of(new String[]{"a", "b"}, new String[]{"b", "a"},
                new String[]{"a", "c"}, new String[]{"c", "a"}, new String[]{"b", "c"}, new String[]{"c", "b"})) {
            link(pair[0] + pair[1], pair[0], pair[1], "car", "bike");
        }
    }

    private void terminals() {
        node("entry", -100, 0); node("exit", 300, 0);
        link(IN, "entry", "a", "car").getAttributes().putAttribute("borderEndpoint", "true");
        link(OUT, "b", "exit", "car").getAttributes().putAttribute("borderEndpoint", "true");
    }

    private MinimumNetworkFinder finder() {
        return new MinimumNetworkFinder(extent, new RoadNetwork(scenario.getNetwork(), Set.of("car", "bike")), 2, 1);
    }

    private NetworkCutter cutter() { return new NetworkCutter(scenario, finder()); }

    @Test public void terminalPreservationDoesNotReintroduceTurnBlockedOrdinaryBranches() {
        for (boolean withTerminals : List.of(false, true)) {
            var f = new TestTurnAwareCutterConnectivity(); f.core(); if (withTerminals) f.terminals();
            f.node("dead", 400, 100);
            f.link("to_dead", "a", "dead", "car", "bike"); f.link("from_dead", "dead", "a", "car", "bike");
            f.ban("to_dead", "car", "from_dead");
            f.cutter().keepLargestConnectedPartPerMode(f.scenario.getNetwork(), Set.of("car", "bike"));
            assertEquals(Set.of("bike"), f.get("to_dead").getAllowedModes());
            assertEquals(Set.of("bike"), f.get("from_dead").getAllowedModes());
            assertEquals(Set.of("car", "bike"), f.get("ab").getAllowedModes());
            if (withTerminals) {
                assertEquals(Set.of("car"), f.get(IN).getAllowedModes());
                assertEquals(Set.of("car"), f.get(OUT).getAllowedModes());
            }
        }
    }

    @Test public void unreachableTerminalsRespectSingleAndMultiLinkRestrictionsWithoutPartialChanges() {
        for (boolean entrance : List.of(true, false)) for (boolean multiLink : List.of(false, true)) {
            var f = new TestTurnAwareCutterConnectivity(); f.core();
            f.node("terminal", 500, 0); f.node("p", 400, 0); f.node("q", 300, 0);
            String id = entrance ? IN : OUT;
            if (entrance) {
                f.link(id, "terminal", "p", "car"); f.link("pq", "p", "q", "car"); f.link("qa", "q", "a", "car");
                if (multiLink) f.ban(id, "car", "pq", "qa"); else f.ban(id, "car", "pq");
            } else {
                f.link("aq", "a", "q", "car"); f.link("qp", "q", "p", "car"); f.link(id, "p", "terminal", "car");
                if (multiLink) f.ban("aq", "car", "qp", id); else f.ban("qp", "car", id);
            }
            try {
                f.cutter().keepLargestConnectedPartPerMode(f.scenario.getNetwork(), Set.of("bike", "car"));
                fail("Physical connectivity must not conceal a prohibited terminal journey");
            } catch (IllegalStateException expected) {
                assertTrue(expected.getMessage(), expected.getMessage().contains(id));
                assertTrue(expected.getMessage(), expected.getMessage().contains("turn restrictions"));
            }
            assertEquals(Set.of("car"), f.get(id).getAllowedModes());
            assertEquals(Set.of("car", "bike"), f.get("ab").getAllowedModes());
        }
    }

    @Test public void multiLinkRestrictionCanBeBypassedByLegalOutsideDetour() throws Exception {
        core(); node("entry", 700, 0); node("p", 600, 0); node("q", 500, 0); node("r", 400, 100);
        link(IN, "entry", "p", "car"); link("pq", "p", "q", "car"); link("qa", "q", "a", "car");
        link("qr", "q", "r", "car"); link("rb", "r", "b", "car");
        ban(IN, "car", "pq", "qa");
        var minimum = finder().run(Set.of(Id.createLinkId(IN), Id.createLinkId("ab")), "car");
        assertTrue(minimum.containsAll(List.of(IN, "pq", "qr", "rb").stream().map(Id::createLinkId).toList()));
        cutter().keepLargestConnectedPartPerMode(scenario.getNetwork(), Set.of("car"));
        assertEquals(Set.of("car"), get("qr").getAllowedModes());
        assertEquals(Set.of("car"), get("rb").getAllowedModes());
        // The forbidden approach to qa must not be confused with its unrestricted physical node.
        assertTrue(get("qa").getAllowedModes().isEmpty());
        assertTrue(DisallowedNextLinksUtils.isValid(scenario.getNetwork()));
    }

    @Test public void cuttingPreservesOutsideRoadsNeededForTownConnectivity() throws Exception {
        core(); terminals(); node("p", 400, 0); node("q", 500, 0); node("r", 600, 100);
        link("bp", "b", "p", "car"); link("town", "p", "q", "car");
        link("qa", "q", "a", "car"); link("qr", "q", "r", "car"); link("rb", "r", "b", "car");
        ban("town", "car", "qa");
        var facility = scenario.getActivityFacilities().getFactory().createActivityFacility(
                Id.create("town", org.matsim.facilities.ActivityFacility.class), get("town").getCoord(), get("town").getId());
        scenario.getActivityFacilities().addActivityFacility(facility);
        LinkRegionClassifier.classify(scenario.getNetwork(), extent);
        var cutter = cutter(); cutter.run(scenario.getNetwork(), Set.of("car"));
        cutter.keepLargestConnectedPartPerMode(scenario.getNetwork(), Set.of("car"));
        assertEquals(Set.of("car"), get("qr").getAllowedModes());
        assertEquals(Set.of("car"), get("rb").getAllowedModes());
        var time = new FreeSpeedTravelTime();
        var router = new SpeedyALTFactory().createPathCalculator(scenario.getNetwork(), new OnlyTimeDependentTravelDisutility(time), time);
        var path = router.calcLeastCostPath(get("town"), get("ab"), 0, null, null);
        assertNotNull(path);
        assertTrue(path.links.stream().anyMatch(link -> link.getId().equals(Id.createLinkId("qr"))));
        assertTrue(path.links.stream().noneMatch(link -> link.getId().equals(Id.createLinkId("qa"))));
        assertTrue(DisallowedNextLinksUtils.isValid(scenario.getNetwork()));
    }

    @Test public void minimumNetworkPropagatesTurnBlockedTerminalFailureFromWorker() throws Exception {
        core(); node("entry", 600, 0); node("p", 500, 0); node("q", 400, 0);
        link(IN, "entry", "p", "car"); link("pq", "p", "q", "car"); link("qa", "q", "a", "car");
        ban(IN, "car", "pq", "qa");
        try { finder().run(Set.of(Id.createLinkId(IN)), "car"); fail("Expected unreachable entrance"); }
        catch (IllegalStateException expected) {
            assertNotNull(expected.getCause()); assertTrue(expected.getMessage(), expected.getMessage().contains(IN));
        }
    }

    @Test public void restrictionsAreModeSpecificAndStaleSequencesAreRemovedFromOutput() {
        core(); terminals();
        ban(IN, "bus", "ab");
        ban("ab", "car", "missing_link");
        ban("ab", "car", "ba");
        cutter().keepLargestConnectedPartPerMode(scenario.getNetwork(), Set.of("car", "bike"));
        assertEquals(Set.of("car"), get(IN).getAllowedModes());
        assertEquals(Set.of("car", "bike"), get("ab").getAllowedModes());
        assertTrue(DisallowedNextLinksUtils.isValid(scenario.getNetwork()));
        assertEquals(List.of(List.of(Id.createLinkId("ba"))), NetworkUtils.getDisallowedNextLinks(get("ab")).getDisallowedLinkSequences("car"));
    }

    @Test public void requiredAnchorsCannotLoseTheirModeDuringFinalCleaning() throws Exception {
        core(); terminals(); node("p", 400, 0); node("q", 500, 0);
        link("bp", "b", "p", "car"); link("town", "p", "q", "car"); link("qa", "q", "a", "car");
        var facility = scenario.getActivityFacilities().getFactory().createActivityFacility(
                Id.create("required", org.matsim.facilities.ActivityFacility.class), get("town").getCoord(), get("town").getId());
        scenario.getActivityFacilities().addActivityFacility(facility);
        LinkRegionClassifier.classify(scenario.getNetwork(), extent);
        var cutter = cutter(); cutter.run(scenario.getNetwork(), Set.of("car"));
        scenario.getNetwork().removeLink(Id.createLinkId("qa"));
        try { cutter.keepLargestConnectedPartPerMode(scenario.getNetwork(), Set.of("car")); fail("Required town became disconnected"); }
        catch (IllegalStateException expected) {
            assertTrue(expected.getMessage(), expected.getMessage().contains("town"));
            assertTrue(expected.getMessage(), expected.getMessage().contains("required links"));
        }
        assertEquals(Set.of("car"), get("town").getAllowedModes());
    }

    @Test public void nationalScaleTraversalDoesNotDependOnJavaRecursionDepth() {
        int size = 12000;
        for (int i = 0; i < size; i++) node("ring" + i, i, 0);
        for (int i = 0; i < size; i++) link("ring" + i, "ring" + i, "ring" + ((i + 1) % size), "car");
        node("entry", -1, 0); node("exit", size, 0);
        link(IN, "entry", "ring0", "car"); link(OUT, "ring6000", "exit", "car");
        cutter().keepLargestConnectedPartPerMode(scenario.getNetwork(), Set.of("car"));
        assertEquals(size + 2, scenario.getNetwork().getLinks().values().stream().filter(l -> l.getAllowedModes().contains("car")).count());
    }

    @Test public void referenceSelectionAvoidsNearbyOrdinarySources() throws Exception {
        core(); node("source", 200, 0);
        link("000_unreachable_reference", "source", "a", "car");
        var minimum = finder().run(Set.of(Id.createLinkId("bc")), "car");
        assertTrue(minimum.contains(Id.createLinkId("bc")));
        assertFalse(minimum.contains(Id.createLinkId("000_unreachable_reference")));
    }

    @Test public void preservesCoreWhenEveryReferenceCarriesMultipleTurnHistories() throws Exception {
        core();
        for (String id : List.of("ab", "ba", "ac", "ca", "bc", "cb")) {
            String reverse = "" + id.charAt(1) + id.charAt(0);
            ban(id, "car", reverse, id);
        }
        var result = org.eqasim.core.components.routing.speedy.SpeedyNetworkConnectivity.analyze(
                scenario.getNetwork(), "car", Set.of(), Set.of());
        assertEquals(6, result.coreLinks().size());
        assertTrue(result.referenceLinks().isEmpty());
        var minimum = finder().run(Set.of(Id.createLinkId("ab")), "car");
        assertTrue(minimum.containsAll(result.coreLinks()));
    }

    private void populationRoute(String mode, String... ids) {
        var factory = scenario.getPopulation().getFactory();
        var person = factory.createPerson(Id.createPersonId("retained_traveller"));
        var plan = factory.createPlan(); var leg = factory.createLeg(mode);
        var route = (org.matsim.core.population.routes.NetworkRoute) new org.matsim.core.population.routes.LinkNetworkRouteFactory()
                .createRoute(Id.createLinkId(ids[0]), Id.createLinkId(ids[ids.length - 1]));
        route.setLinkIds(Id.createLinkId(ids[0]), java.util.Arrays.stream(ids).skip(1).limit(ids.length - 2).map(Id::createLinkId).toList(),
                Id.createLinkId(ids[ids.length - 1]));
        leg.setRoute(route); plan.addLeg(leg); person.addPlan(plan); scenario.getPopulation().addPerson(person);
    }

    @Test public void retainedRoutesMustRespectTheirModeAndCompleteTurnSequences() {
        core(); ban("ab", "car", "bc", "ca"); populationRoute("car", "ab", "bc", "ca");
        var error = assertThrows(IllegalStateException.class,
                () -> org.eqasim.core.scenario.cutter.network.CutterRouteValidator.check(scenario, Set.of("car")));
        assertTrue(error.getMessage(), error.getMessage().contains("retained_traveller"));
        assertTrue(error.getMessage(), error.getMessage().contains("prohibited turn sequence"));
        scenario.getPopulation().getPersons().clear(); populationRoute("car", "ab", "bc");
        // Ending before the prohibited sequence is complete is legal.
        org.eqasim.core.scenario.cutter.network.CutterRouteValidator.check(scenario, Set.of("car"));
        get("bc").setAllowedModes(Set.of("bike"));
        error = assertThrows(IllegalStateException.class,
                () -> org.eqasim.core.scenario.cutter.network.CutterRouteValidator.check(scenario, Set.of("car")));
        assertTrue(error.getMessage(), error.getMessage().contains("no longer allows this mode"));
    }

    @Test public void retainedRoutesRejectDiscontinuityAndIgnoreOtherModesRestrictions() {
        core(); ban("ab", "bus", "bc"); populationRoute("car", "ab", "bc");
        org.eqasim.core.scenario.cutter.network.CutterRouteValidator.check(scenario, Set.of("car"));
        scenario.getPopulation().getPersons().clear(); populationRoute("car", "ab", "ca");
        var error = assertThrows(IllegalStateException.class,
                () -> org.eqasim.core.scenario.cutter.network.CutterRouteValidator.check(scenario, Set.of("car")));
        assertTrue(error.getMessage(), error.getMessage().contains("discontinuous links"));
    }

    @Test public void minimumNetworkRetainsOutsideDetourForRestrictedDestinationApproach() throws Exception {
        node("a", 100, 0); node("b", 200, 0); node("d", 300, 0); node("c", 400, 100);
        link("ab", "a", "b", "car"); link("ba", "b", "a", "car");
        link("destination", "b", "d", "car"); link("da", "d", "a", "car");
        link("outside_ac", "a", "c", "car"); link("outside_cb", "c", "b", "car");
        ban("ab", "car", "destination");
        var minimum = finder().run(Set.of(Id.createLinkId("ab"), Id.createLinkId("ba"), Id.createLinkId("destination")), "car");
        // Merely reaching b after ab is insufficient: the final turn onto destination is prohibited.
        assertTrue("A legal approach requires the outside detour", minimum.contains(Id.createLinkId("outside_ac")));
        assertTrue("A legal approach requires the outside detour", minimum.contains(Id.createLinkId("outside_cb")));
        scenario.getNetwork().getLinks().keySet().stream().filter(id -> !minimum.contains(id)).toList()
                .forEach(scenario.getNetwork()::removeLink);
        cutter().keepLargestConnectedPartPerMode(scenario.getNetwork(), Set.of("car"));
        assertEquals(Set.of("car"), get("destination").getAllowedModes());
    }
}
