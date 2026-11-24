package org.eqasim.scenario.cutter.network;

import static org.junit.Assert.*;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

import org.eqasim.core.scenario.cutter.extent.ScenarioExtent;
import org.eqasim.core.scenario.cutter.extent.LinkRegionClassifier;
import org.eqasim.core.scenario.cutter.network.MinimumNetworkFinder;
import org.eqasim.core.scenario.cutter.network.NetworkCutter;
import org.eqasim.core.scenario.cutter.network.RoadNetwork;
import org.eqasim.core.scenario.cutter.network.TerminalCarRoutingModule;
import org.eqasim.core.scenario.validation.ScenarioValidator;
import org.junit.Test;
import org.junit.Rule;
import org.junit.rules.TemporaryFolder;
import org.matsim.core.controler.Controler;
import org.matsim.core.config.groups.ScoringConfigGroup.ActivityParams;
import org.matsim.api.core.v01.events.handler.PersonArrivalEventHandler;
import org.matsim.vehicles.VehicleUtils;
import org.matsim.api.core.v01.Coord;
import org.matsim.api.core.v01.Id;
import org.matsim.api.core.v01.Scenario;
import org.matsim.api.core.v01.network.Link;
import org.matsim.core.config.ConfigUtils;
import org.matsim.core.population.PopulationUtils;
import org.matsim.core.population.routes.LinkNetworkRouteFactory;
import org.matsim.core.population.routes.NetworkRoute;
import org.matsim.core.router.DijkstraFactory;
import org.matsim.core.router.costcalculators.OnlyTimeDependentTravelDisutility;
import org.matsim.core.scenario.ScenarioUtils;
import org.matsim.core.trafficmonitoring.FreeSpeedTravelTime;

public class TestBorderEndpointNetworks {
    @Rule public TemporaryFolder temporary = new TemporaryFolder();
    private static final String IN = "borderEndpoint:in:original:123:segment:0";
    private static final String OUT = "borderEndpoint:out:original:456:segment:1";
    private final Scenario scenario = ScenarioUtils.createScenario(ConfigUtils.createConfig());
    private final ScenarioExtent extent = new ScenarioExtent() {
        public boolean isInside(Coord c) { return c.getX() >= 100 && c.getX() <= 200; }
        public List<Coord> computeEuclideanIntersections(Coord a, Coord b) { return List.of(); }
        public Coord getInteriorPoint() { return new Coord(150, 0); }
    };

    private void node(String id, double x, double y) {
        var n = scenario.getNetwork(); n.addNode(n.getFactory().createNode(Id.createNodeId(id), new Coord(x, y)));
    }
    private Link link(String id, String from, String to, Set<String> modes) {
        var n = scenario.getNetwork();
        var l = n.getFactory().createLink(Id.createLinkId(id), n.getNodes().get(Id.createNodeId(from)), n.getNodes().get(Id.createNodeId(to)));
        l.setLength(100); l.setFreespeed(10); l.setCapacity(2000); l.setNumberOfLanes(1); l.setAllowedModes(modes);
        n.addLink(l); return l;
    }
    private void core() {
        node("a", 100, 0); node("b", 200, 0); node("c", 150, 100);
        link("road_forward", "a", "b", Set.of("car", "bike"));
        link("road_reverse", "b", "a", Set.of("car", "bike"));
        link("ac", "a", "c", Set.of("car", "bike")); link("ca", "c", "a", Set.of("car", "bike"));
        link("bc", "b", "c", Set.of("car", "bike")); link("cb", "c", "b", Set.of("car", "bike"));
    }
    private void endpoints(boolean corridors) {
        core(); node("entry", 0, 0); node("exit", 500, 0);
        if (corridors) {
            node("approach", 50, 0); node("departure", 400, 0);
            link("entry_road", "approach", "a", Set.of("car"));
            link("exit_road", "b", "departure", Set.of("car"));
        }
        link(IN, "entry", corridors ? "approach" : "a", Set.of("car")).getAttributes().putAttribute("borderEndpoint", "true");
        link(OUT, corridors ? "departure" : "b", "exit", Set.of("car")).getAttributes().putAttribute("borderEndpoint", "true");
    }
    private MinimumNetworkFinder finder() {
        return new MinimumNetworkFinder(extent, new RoadNetwork(scenario.getNetwork(), Set.of("car", "bike")), 3, 1);
    }
    private NetworkCutter cutter() { return new NetworkCutter(scenario, finder()); }

    @Test public void minimumNetworkRetainsRequiredTerminalPathsWithoutRequestingImpossibleDirections() throws Exception {
        endpoints(true);
        var ids = finder().run(Set.of(Id.createLinkId(IN), Id.createLinkId(OUT)), "car");
        for (String id : List.of(IN, OUT, "entry_road", "exit_road")) assertTrue(id, ids.contains(Id.createLinkId(id)));
        assertTrue(finder().run(Set.of(Id.createLinkId("road_forward"), Id.createLinkId("road_reverse")), "car")
                .containsAll(Set.of(Id.createLinkId("road_forward"), Id.createLinkId("road_reverse"))));
        try { finder().run(Set.of(Id.createLinkId(IN)), "bike"); fail("Car-only connector must not be used by bike"); }
        catch (IllegalArgumentException e) { assertTrue(e.getMessage(), e.getMessage().contains(IN)); }
    }

    @Test public void cleaningRetainsTerminalCorridorsAndDoesNotAddModesOrKeepUnrelatedDeadEnds() {
        endpoints(true); node("dead", 300, 100);
        link("ordinary_dead_end", "a", "dead", Set.of("car", "bike"));
        cutter().keepLargestConnectedPartPerMode(scenario.getNetwork(), Set.of("car", "bike"));
        for (String id : List.of(IN, OUT, "entry_road", "exit_road")) {
            assertEquals(id, Set.of("car"), scenario.getNetwork().getLinks().get(Id.createLinkId(id)).getAllowedModes());
        }
        assertTrue(scenario.getNetwork().getLinks().get(Id.createLinkId("ordinary_dead_end")).getAllowedModes().isEmpty());
        assertEquals(Set.of("car", "bike"), scenario.getNetwork().getLinks().get(Id.createLinkId("road_forward")).getAllowedModes());
        assertEquals("true", scenario.getNetwork().getLinks().get(Id.createLinkId(IN)).getAttributes().getAttribute("borderEndpoint"));
        assertEquals(0, scenario.getNetwork().getNodes().get(Id.createNodeId("entry")).getInLinks().size());
        assertEquals(0, scenario.getNetwork().getNodes().get(Id.createNodeId("exit")).getOutLinks().size());
    }

    @Test public void cutScenarioValidatesAndCanRouteEntranceToExitButNotBackwards() throws Exception {
        cutAndValidateJourney(false);
    }

    @Test public void routedJourneyRetainsOneWayConnectingRoadsOutsideCore() throws Exception {
        cutAndValidateJourney(true);
    }

    private void cutAndValidateJourney(boolean corridors) throws Exception {
        endpoints(corridors);
        var f = scenario.getPopulation().getFactory(); var p = f.createPerson(Id.createPersonId("traveller"));
        var plan = f.createPlan();
        for (boolean origin : List.of(true, false)) {
            var link = scenario.getNetwork().getLinks().get(Id.createLinkId(origin ? IN : OUT));
            var facility = scenario.getActivityFacilities().getFactory().createActivityFacility(
                    Id.create(origin ? "home" : "work", org.matsim.facilities.ActivityFacility.class), link.getCoord(), link.getId());
            facility.addActivityOption(scenario.getActivityFacilities().getFactory().createActivityOption(origin ? "home" : "work"));
            scenario.getActivityFacilities().addActivityFacility(facility);
            var activity = PopulationUtils.createActivityFromCoordAndLinkId(origin ? "home" : "work", facility.getCoord(), link.getId());
            activity.setFacilityId(facility.getId());
            if (origin) { activity.setEndTime(100); plan.addActivity(activity); }
            else plan.addActivity(activity);
            if (origin) {
                var leg = PopulationUtils.createLeg("car"); leg.setRoutingMode("car"); leg.setDepartureTime(100); leg.setTravelTime(30);
                var route = (NetworkRoute) new LinkNetworkRouteFactory().createRoute(Id.createLinkId(IN), Id.createLinkId(OUT));
                route.setLinkIds(Id.createLinkId(IN), (corridors ? List.of("entry_road", "road_forward", "exit_road")
                        : List.of("road_forward")).stream().map(Id::createLinkId).toList(), Id.createLinkId(OUT));
                route.setDistance(300); route.setTravelTime(30); leg.setRoute(route); plan.addLeg(leg);
            }
        }
        p.addPlan(plan); scenario.getPopulation().addPerson(p);
        LinkRegionClassifier.classify(scenario.getNetwork(), extent);
        var cutter = cutter(); cutter.run(scenario.getNetwork(), Set.of("car", "bike"));
        cutter.keepLargestConnectedPartPerMode(scenario.getNetwork(), Set.of("car", "bike"));
        new ScenarioValidator().checkScenario(scenario);
        var time = new FreeSpeedTravelTime();
        var router = new DijkstraFactory().createPathCalculator(scenario.getNetwork(), new OnlyTimeDependentTravelDisutility(time), time);
        var route = router.calcLeastCostPath(scenario.getNetwork().getNodes().get(Id.createNodeId("entry")),
                scenario.getNetwork().getNodes().get(Id.createNodeId("exit")), 100, p, null);
        assertNotNull(route);
        assertEquals((corridors ? List.of(IN, "entry_road", "road_forward", "exit_road", OUT)
                        : List.of(IN, "road_forward", OUT)).stream().map(Id::createLinkId).toList(),
                route.links.stream().map(Link::getId).toList());
        assertNull(router.calcLeastCostPath(scenario.getNetwork().getNodes().get(Id.createNodeId("exit")),
                scenario.getNetwork().getNodes().get(Id.createNodeId("entry")), 100, p, null));

        // Exercise real MATSim routing and QSim: a valid one-way source/sink is not a disconnected-network error.
        var config = scenario.getConfig(); config.transit().setUseTransit(false);
        config.controller().setLastIteration(0); config.controller().setWriteEventsInterval(0);
        config.controller().setWritePlansInterval(0); config.qsim().setEndTime(1000.0);
        config.qsim().setVehiclesSource(org.matsim.core.config.groups.QSimConfigGroup.VehiclesSource.fromVehiclesData);
        config.controller().setOutputDirectory(temporary.newFolder().toString());
        config.controller().setOverwriteFileSetting(org.matsim.core.controler.OutputDirectoryHierarchy.OverwriteFileSetting.overwriteExistingFiles);
        for (String type : List.of("home", "work")) {
            var params = new ActivityParams(type); params.setScoringThisActivityAtAll(false); config.scoring().addActivityParams(params);
        }
        var carType = VehicleUtils.createVehicleType(Id.createVehicleTypeId("car")); carType.setNetworkMode("car");
        scenario.getVehicles().addVehicleType(carType);
        var carId = Id.createVehicleId("traveller:car"); scenario.getVehicles().addVehicle(VehicleUtils.createVehicle(carId, carType));
        VehicleUtils.insertVehicleIdsIntoAttributes(p, java.util.Map.of("car", carId));
        ((NetworkRoute) ((org.matsim.api.core.v01.population.Leg) plan.getPlanElements().get(1)).getRoute()).setVehicleId(carId);
        var controller = new Controler(scenario); controller.addOverridingModule(new TerminalCarRoutingModule());
        var consistency = config.routing().getNetworkRouteConsistencyCheck();
        var injector = controller.getInjector();
        var tripRouter = injector.getInstance(org.matsim.core.router.TripRouter.class);
        var routed = tripRouter.calcRoute("car", scenario.getActivityFacilities().getFacilities().get(Id.create("home", org.matsim.facilities.ActivityFacility.class)),
                scenario.getActivityFacilities().getFacilities().get(Id.create("work", org.matsim.facilities.ActivityFacility.class)), 100, p,
                new org.matsim.utils.objectattributes.attributable.AttributesImpl());
        assertTrue(routed.stream().anyMatch(e -> e instanceof org.matsim.api.core.v01.population.Leg leg
                && leg.getMode().equals("car") && leg.getRoute() instanceof NetworkRoute nr
                && nr.getStartLinkId().equals(Id.createLinkId(IN)) && nr.getEndLinkId().equals(Id.createLinkId(OUT))));
        var arrivals = new java.util.ArrayList<org.matsim.api.core.v01.events.PersonArrivalEvent>();
        controller.getEvents().addHandler((PersonArrivalEventHandler) event -> { if (event.getLegMode().equals("car")) arrivals.add(event); });
        controller.run();
        assertEquals(1, arrivals.size()); assertEquals(p.getId(), arrivals.getFirst().getPersonId());
        assertEquals(Id.createLinkId(OUT), arrivals.getFirst().getLinkId());
        assertEquals(consistency, config.routing().getNetworkRouteConsistencyCheck());
        new ScenarioValidator().checkScenario(scenario);
    }

    @Test public void unreachableEntranceAndExitFailuresReachTheCallerAndRespectAllowedModes() throws Exception {
        for (boolean entrance : List.of(true, false)) {
            String id = entrance ? IN : OUT;
            var test = new TestBorderEndpointNetworks(); test.core(); test.node("u", -200, 0); test.node("v", -100, 0);
            test.link(id, "u", "v", Set.of("car"));
            // A bike-only connection must not make a car terminal look reachable.
            if (entrance) test.link("bike_only", "v", "a", Set.of("bike"));
            else test.link("bike_only", "b", "u", Set.of("bike"));
            var before = new HashSet<>(test.scenario.getNetwork().getLinks().keySet());
            try { test.finder().run(Set.of(Id.createLinkId(id), Id.createLinkId("road_forward")), "car"); fail("Expected failure"); }
            catch (IllegalStateException e) {
                assertNotNull(e.getCause()); assertTrue(e.getMessage(), e.getMessage().contains(id));
                assertTrue(e.getMessage(), e.getMessage().contains("car"));
                assertTrue(e.getMessage(), e.getMessage().contains(entrance ? "connector/link -> reference" : "reference -> connector/link"));
            }
            assertEquals(before, test.scenario.getNetwork().getLinks().keySet());
            var required = test.scenario.getNetwork().getLinks().get(Id.createLinkId(id));
            var facility = test.scenario.getActivityFacilities().getFactory().createActivityFacility(
                    Id.create("required", org.matsim.facilities.ActivityFacility.class), required.getCoord(), required.getId());
            test.scenario.getActivityFacilities().addActivityFacility(facility);
            LinkRegionClassifier.classify(test.scenario.getNetwork(), test.extent);
            try { test.cutter().run(test.scenario.getNetwork()); fail("Failed minimum network must abort the entire cut"); }
            catch (IllegalStateException e) { assertTrue(e.getMessage(), e.getMessage().contains(id)); }
            assertEquals(before, test.scenario.getNetwork().getLinks().keySet());
            try { test.cutter().keepLargestConnectedPartPerMode(test.scenario.getNetwork(), Set.of("car", "bike")); fail("Expected cleaning failure"); }
            catch (IllegalStateException e) { assertTrue(e.getMessage(), e.getMessage().contains(id)); }
            assertEquals(Set.of("car"), test.scenario.getNetwork().getLinks().get(Id.createLinkId(id)).getAllowedModes());
        }
    }

    @Test public void ordinaryOneWayLinksStillRequireBothDirectionsEvenWithMarkerAttribute() throws Exception {
        core(); node("source", 0, 0);
        link("ordinary_source", "source", "a", Set.of("car")).getAttributes().putAttribute("borderEndpoint", "true");
        try { finder().run(Set.of(Id.createLinkId("ordinary_source")), "car"); fail("Expected ordinary-link failure"); }
        catch (IllegalStateException e) {
            assertTrue(e.getMessage(), e.getMessage().contains("ORDINARY"));
            assertTrue(e.getMessage(), e.getMessage().contains("reference -> connector/link"));
        }
    }
}
