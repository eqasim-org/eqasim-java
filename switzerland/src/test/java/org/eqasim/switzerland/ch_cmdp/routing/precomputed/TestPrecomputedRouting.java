package org.eqasim.switzerland.ch_cmdp.routing.precomputed;

import static org.junit.Assert.*;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;
import java.util.zip.GZIPOutputStream;
import org.eqasim.switzerland.ch_cmdp.SwitzerlandConfigurator;
import org.eqasim.switzerland.ch_cmdp.routing.ActiveModeRouting;
import org.eqasim.switzerland.ch_cmdp.routing.bike.*;
import org.eqasim.switzerland.ch_cmdp.routing.walk.WalkConfigGroup;
import org.eqasim.switzerland.ch_cmdp.memory.ScenarioAttributeCleaner;
import org.eqasim.switzerland.ch_cmdp.mode_choice.utilities.predictors.SwissBikePredictor;
import org.eqasim.switzerland.ch_cmdp.routing.walk.WalkModule;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.matsim.api.core.v01.*;
import org.matsim.api.core.v01.network.Link;
import org.matsim.api.core.v01.network.Network;
import org.matsim.api.core.v01.population.*;
import org.matsim.core.config.*;
import org.matsim.core.controler.AbstractModule;
import org.matsim.core.controler.Controler;
import org.matsim.core.network.NetworkUtils;
import org.matsim.core.population.PopulationUtils;
import org.matsim.core.population.routes.NetworkRoute;
import org.matsim.core.population.routes.RouteUtils;
import org.matsim.core.router.*;
import org.matsim.core.router.util.LeastCostPathCalculator.Path;
import org.matsim.core.scenario.ScenarioUtils;
import org.matsim.core.utils.timing.TimeInterpretation;
import org.matsim.facilities.*;
import org.matsim.utils.objectattributes.attributable.AttributesImpl;
import org.matsim.vehicles.VehicleType;
import org.matsim.vehicles.VehicleUtils;

public class TestPrecomputedRouting {
    private static final String HEADER = "person_id,trip_id,origin_facility_id,destination_facility_id,distance_m,travel_time_s\n";
    @Rule public TemporaryFolder temporary = new TemporaryFolder();

    private Scenario scenario(String contents, boolean compressed) throws Exception {
        var file = temporary.newFile(compressed ? "metrics.csv.gz" : "metrics.csv");
        if (compressed) try (var out = new GZIPOutputStream(Files.newOutputStream(file.toPath()))) {
            out.write(contents.getBytes(StandardCharsets.UTF_8));
        } else Files.writeString(file.toPath(), contents);
        var config = ConfigUtils.createConfig(new WalkConfigGroup(), new BikeConfigGroup());
        config.setContext(temporary.getRoot().toURI().toURL());
        var walk = ConfigUtils.addOrGetModule(config, WalkConfigGroup.class);
        walk.setType(WalkConfigGroup.Type.precomputed); walk.getPrecomputed().setFile(file.getName());
        var bike = ConfigUtils.addOrGetModule(config, BikeConfigGroup.class);
        bike.setType(BikeConfigGroup.Type.precomputed); bike.getPrecomputed().setFile(file.getName());
        return ScenarioUtils.createScenario(config);
    }

    private static RoutingRequest request(String person, String trip, String from, String to, double departure) {
        var attributes = new AttributesImpl(); attributes.putAttribute("trip_id", trip);
        return DefaultRoutingRequest.of(facility(from, "l0"), facility(to, "l2"), departure,
                PopulationUtils.getFactory().createPerson(Id.createPersonId(person)), attributes);
    }

    private static ActivityFacility facility(String id, String link) {
        return FacilitiesUtils.createActivityFacilities().getFactory()
                .createActivityFacility(Id.create(id, ActivityFacility.class), new Coord(50, 0), Id.createLinkId(link));
    }

    @Test public void loadsQuotedGzipAndRelativePathsAndBypassesTeleportationBackends() throws Exception {
        var scenario = scenario(HEADER + "\"p,1\",0,home,work,1234.5,876.25\n", true);
        var data = new PrecomputedRoutes(scenario);
        for (String mode : List.of("walk", "bike")) {
            var router = PrecomputedRouting.teleportation(mode, data, () -> { throw new AssertionError("No delegate needed"); });
            var first = (Leg) router.calcRoute(request("p,1", "0", "home", "work", 100)).getFirst();
            assertEquals(1234.5, first.getRoute().getDistance(), 0);
            assertEquals(876.25, first.getTravelTime().seconds(), 0);
            assertEquals(876.25, first.getRoute().getTravelTime().seconds(), 0);
            assertEquals(100, first.getDepartureTime().seconds(), 0);
            first.getRoute().setDistance(0);
            var second = (Leg) router.calcRoute(request("p,1", "0", "home", "work", 500)).getFirst();
            assertNotSame(first.getRoute(), second.getRoute());
            assertEquals(1234.5, second.getRoute().getDistance(), 0);
            assertEquals(500, second.getDepartureTime().seconds(), 0);
        }
    }

    @Test public void unmatchedPersonsTripsAndAccessEndpointsUseTheNormalRouter() throws Exception {
        var data = new PrecomputedRoutes(scenario(HEADER + "p,0,home,work,1000,100\n", false));
        var calls = new AtomicInteger(); var creations = new AtomicInteger();
        List<PlanElement> fallback = List.of(PopulationUtils.createLeg("walk"));
        var router = PrecomputedRouting.teleportation("walk", data, () -> {
            creations.incrementAndGet(); return request -> { calls.incrementAndGet(); return fallback; };
        });
        assertSame(fallback, router.calcRoute(request("unknown", "0", "home", "work", 0)));
        assertSame(fallback, router.calcRoute(request("p", "other-trip", "home", "work", 0)));
        assertSame(fallback, router.calcRoute(request("p", "0", "home", "access-link", 0)));
        assertSame(fallback, router.calcRoute(request("p", "0", "work", "home", 0)));
        assertEquals(4, calls.get()); assertEquals(1, creations.get());
    }

    private static List<? extends PlanElement> networkItinerary() {
        var route = RouteUtils.createLinkNetworkRouteImpl(Id.createLinkId("l0"), Id.createLinkId("l2"));
        route.setLinkIds(route.getStartLinkId(), List.of(Id.createLinkId("l1")), route.getEndLinkId());
        route.setVehicleId(Id.createVehicleId("p:bike")); route.setDistance(300); route.setTravelTime(60);
        var leg = PopulationUtils.createLeg("bike"); leg.setRoute(route); leg.setTravelTime(60); leg.setDepartureTime(100);
        var access = PopulationUtils.createLeg("walk"); access.setTravelTime(10);
        var accessRoute = RouteUtils.createGenericRouteImpl(Id.createLinkId("l0"), Id.createLinkId("l0"));
        accessRoute.setDistance(20); accessRoute.setTravelTime(10); access.setRoute(accessRoute);
        var stage = PopulationUtils.createActivityFromLinkId("bike interaction", Id.createLinkId("l0")); stage.setMaximumDuration(0);
        return List.of(access, stage, leg);
    }

    /** Emulates MATSim's itinerary construction around the injected path calculator, including fresh access legs. */
    private static RoutingModule cachedRouter(PrecomputedBikeRoutes cache, AtomicInteger searches,
            Supplier<List<? extends PlanElement>> itinerary) {
        var network = NetworkUtils.createNetwork();
        for (int i = 0; i < 4; i++) NetworkUtils.createAndAddNode(network, Id.createNodeId(i), new Coord(i * 100, 0));
        for (int i = 0; i < 3; i++) NetworkUtils.createAndAddLink(network, Id.createLinkId("l" + i),
                network.getNodes().get(Id.createNodeId(i)), network.getNodes().get(Id.createNodeId(i + 1)), 100, 10, 1000, 1);
        return cache.wrap(factory -> {
            var calculator = factory.createPathCalculator(network, null, null);
            return request -> {
                var path = calculator.calcLeastCostPath(network.getLinks().get(Id.createLinkId("l0")),
                        network.getLinks().get(Id.createLinkId("l2")), request.getDepartureTime(), request.getPerson(), null);
                var elements = new ArrayList<PlanElement>();
                for (var element : itinerary.get()) {
                    if (element instanceof Activity activity) elements.add(PopulationUtils.createActivity(activity));
                    else {
                        var original = (Leg) element;
                        var copy = PopulationUtils.createLeg(original); copy.setRoute(original.getRoute().clone());
                        if (copy.getMode().equals("bike")) {
                            var route = (NetworkRoute) copy.getRoute();
                            route.setLinkIds(route.getStartLinkId(), path.links.stream().map(link -> link.getId()).toList(), route.getEndLinkId());
                        }
                        elements.add(copy);
                    }
                }
                return elements;
            };
        }, (net, costs, times) -> (from, to, time, person, vehicle) -> {
            searches.incrementAndGet();
            return new Path(List.of(from, to), List.of(net.getLinks().get(Id.createLinkId("l1"))), 60, 60);
        });
    }

    @Test public void sharesOneLazyPathAcrossWorkersAndKeepsFullTripMetricsAndFreshObjects() throws Exception {
        var data = new PrecomputedRoutes(scenario(HEADER + "p,0,home,work,1200,250\nq,0,home,work,1200,250\n", false));
        var cache = new PrecomputedBikeRoutes(data);
        var calls = new AtomicInteger();
        var pool = Executors.newFixedThreadPool(8);
        try {
            var jobs = new ArrayList<Callable<List<? extends PlanElement>>>();
            for (int i = 0; i < 100; i++) {
                double departure = 1000 + i;
                jobs.add(() -> cachedRouter(cache, calls, TestPrecomputedRouting::networkItinerary)
                        .calcRoute(request("p", "0", "home", "work", departure)));
            }
            var futures = pool.invokeAll(jobs);
            assertEquals(1, calls.get());
            for (int i = 0; i < futures.size(); i++) {
                var elements = futures.get(i).get();
                var access = (Leg) elements.get(0); var stage = (Activity) elements.get(1); var bike = (Leg) elements.get(2);
                var route = (NetworkRoute) bike.getRoute();
                assertEquals(List.of(Id.createLinkId("l1")), route.getLinkIds());
                assertEquals(Id.createVehicleId("p:bike"), route.getVehicleId());
                assertEquals(10, access.getTravelTime().seconds(), 0);
                assertEquals(20, access.getRoute().getDistance(), 0);
                assertEquals(250, bike.getTravelTime().seconds(), 0);
                assertEquals(250, route.getTravelTime().seconds(), 0);
                assertEquals(1200, route.getDistance(), 0);
                assertEquals(0, stage.getMaximumDuration().seconds(), 0);
                assertEquals(1010 + i, bike.getDepartureTime().seconds(), 0);
                assertEquals(250.0 / 60, new SwissBikePredictor().predict(null, null, elements).travelTime_min, 1e-12);
            }
            var first = (Leg) futures.getFirst().get().getLast();
            first.getRoute().setDistance(0); ((NetworkRoute) first.getRoute()).setLinkIds(Id.createLinkId("bad"), List.of(), Id.createLinkId("bad"));
            var second = (NetworkRoute) ((Leg) futures.get(1).get().getLast()).getRoute();
            assertEquals(Id.createLinkId("l0"), second.getStartLinkId()); assertEquals(1200, second.getDistance(), 0);
            cachedRouter(cache, calls, TestPrecomputedRouting::networkItinerary)
                    .calcRoute(request("q", "0", "home", "work", 0));
            assertEquals(2, calls.get()); // Identical metrics for another person must not share the first person's route.
            // A new network context (e.g. final export after DSim) cannot inherit the old network's path cache.
            cachedRouter(new PrecomputedBikeRoutes(data), calls, TestPrecomputedRouting::networkItinerary)
                    .calcRoute(request("p", "0", "home", "work", 0));
            assertEquals(3, calls.get());
        } finally { pool.shutdownNow(); }
    }

    @Test public void preservesTeleportationAccessWhenImportedTotalsAreSmaller() throws Exception {
        var data = new PrecomputedRoutes(scenario(HEADER + "p,0,home,work,5,2\n", false));
        var elements = cachedRouter(new PrecomputedBikeRoutes(data), new AtomicInteger(), TestPrecomputedRouting::networkItinerary)
                .calcRoute(request("p", "0", "home", "work", 10));
        var legs = TripStructureUtils.getLegs(elements);
        assertEquals(10, legs.getFirst().getTravelTime().seconds(), 0);
        assertEquals(20, legs.getFirst().getRoute().getDistance(), 0);
        assertEquals(20, legs.getLast().getDepartureTime().seconds(), 0);
        assertEquals(2, legs.getLast().getTravelTime().seconds(), 0);
        assertEquals(5, legs.getLast().getRoute().getDistance(), 0);
        assertEquals(2.0 / 60, new SwissBikePredictor().predict(null, null, elements).travelTime_min, 1e-12);
    }

    @Test public void retainsConstantTimeAccessAndEgressOnCachedBikeRoutes() throws Exception {
        var data = new PrecomputedRoutes(scenario(HEADER + "p,0,home,work,1200,250\n", false));
        var itinerary = new ArrayList<PlanElement>(networkItinerary());
        var access = (Leg) itinerary.getFirst(); access.setMode("non_network_walk");
        itinerary.add(PopulationUtils.createActivity((Activity) itinerary.get(1)));
        itinerary.add(PopulationUtils.createLeg(access));
        var router = cachedRouter(new PrecomputedBikeRoutes(data), new AtomicInteger(), () -> itinerary);
        for (double departure : List.of(100.0, 500.0)) {
            var elements = router.calcRoute(request("p", "0", "home", "work", departure));
            var legs = TripStructureUtils.getLegs(elements);
            for (var leg : List.of(legs.getFirst(), legs.getLast())) {
                assertEquals("non_network_walk", leg.getMode());
                assertEquals(10, leg.getTravelTime().seconds(), 0);
                assertEquals(20, leg.getRoute().getDistance(), 0);
                assertNull(leg.getAttributes().getAttribute(PrecomputedRoutes.PRECOMPUTED));
            }
            assertEquals(250, legs.get(1).getTravelTime().seconds(), 0);
            assertEquals(1200, legs.get(1).getRoute().getDistance(), 0);
            assertEquals(departure + 260, legs.getLast().getDepartureTime().seconds(), 0);
            assertEquals(250.0 / 60, new SwissBikePredictor().predict(null, null, elements).travelTime_min, 1e-12);
        }
    }

    @Test public void computesAccessAgainOnEveryRequestWhileReusingTheNetworkPath() throws Exception {
        var data = new PrecomputedRoutes(scenario(HEADER + "p,0,home,work,1200,250\n", false));
        var searches = new AtomicInteger(); var accessCalls = new AtomicInteger();
        var router = cachedRouter(new PrecomputedBikeRoutes(data), searches, () -> {
            var elements = new ArrayList<PlanElement>(networkItinerary());
            var access = (Leg) elements.getFirst();
            double time = 10 * accessCalls.incrementAndGet();
            access.setTravelTime(time); access.getRoute().setTravelTime(time);
            var egress = PopulationUtils.createLeg(access); egress.setRoute(access.getRoute().clone());
            egress.setTravelTime(time / 2); egress.getRoute().setTravelTime(time / 2);
            elements.add(PopulationUtils.createActivity((Activity) elements.get(1))); elements.add(egress);
            return elements;
        });
        var first = TripStructureUtils.getLegs(router.calcRoute(request("p", "0", "home", "work", 100)));
        var second = TripStructureUtils.getLegs(router.calcRoute(request("p", "0", "home", "work", 500)));
        assertEquals(1, searches.get()); assertEquals(2, accessCalls.get());
        assertEquals(10, first.getFirst().getTravelTime().seconds(), 0);
        assertEquals(20, second.getFirst().getTravelTime().seconds(), 0);
        assertEquals(5, first.getLast().getTravelTime().seconds(), 0);
        assertEquals(10, second.getLast().getTravelTime().seconds(), 0);
        assertEquals(250, first.get(1).getTravelTime().seconds(), 0);
        assertEquals(250, second.get(1).getTravelTime().seconds(), 0);
        assertEquals(520, second.get(1).getDepartureTime().seconds(), 0);
        assertEquals(770, second.getLast().getDepartureTime().seconds(), 0);
    }

    @Test public void rejectsInvalidMetricsDuplicateKeysAndMissingColumns() throws Exception {
        for (String row : List.of("p,0,home,work,-1,100", "p,0,home,work,100,NaN",
                "p,0,home,work,Infinity,1", "p,0,home,work,1e100,1", "p,0,home,work,,1")) {
            var scenario = scenario(HEADER + row + "\n", false);
            assertThrows(IllegalArgumentException.class, () -> new PrecomputedRoutes(scenario));
            Files.delete(temporary.getRoot().toPath().resolve("metrics.csv"));
        }
        var duplicate = scenario(HEADER + "p,0,home,work,1,2\np,0,work,home,2,3\n", false);
        assertThrows(IllegalArgumentException.class, () -> new PrecomputedRoutes(duplicate));
        Files.delete(temporary.getRoot().toPath().resolve("metrics.csv"));
        var missing = scenario("person_id,trip_id\np,0\n", false);
        assertThrows(IllegalArgumentException.class, () -> new PrecomputedRoutes(missing));
    }

    @Test public void generatesOnlyMissingTripIdsAndPreservesCustomIdsAcrossPlanCopies() throws Exception {
        var scenario = scenario(HEADER, false);
        var person = PopulationUtils.getFactory().createPerson(Id.createPersonId("p"));
        var plan = PopulationUtils.createPlan(person);
        var a = PopulationUtils.createActivityFromCoord("home", new Coord(0, 0));
        var b = PopulationUtils.createActivityFromCoord("work", new Coord(1, 0));
        var c = PopulationUtils.createActivityFromCoord("home", new Coord(0, 0));
        b.getAttributes().putAttribute("trip_id", "return-trip");
        plan.addActivity(a); plan.addLeg(PopulationUtils.createLeg("car")); plan.addActivity(b);
        plan.addLeg(PopulationUtils.createLeg("car")); plan.addActivity(c); person.addPlan(plan);
        scenario.getPopulation().addPerson(person);
        ScenarioAttributeCleaner.clean(scenario);
        new PrecomputedRoutes(scenario);
        ScenarioAttributeCleaner.clean(scenario);
        assertEquals("0", a.getAttributes().getAttribute("trip_id"));
        assertEquals("return-trip", b.getAttributes().getAttribute("trip_id"));
        assertEquals("return-trip", PopulationUtils.createActivity(b).getAttributes().getAttribute("trip_id"));
    }

    @Test public void configRoundTripAndConfiguratorRegistrationAndDisabledNoIO() throws Exception {
        var config = ConfigUtils.createConfig();
        var configurator = new SwitzerlandConfigurator(new CommandLine.Builder(new String[0]).build());
        configurator.updateConfig(config);
        var walking = ConfigUtils.addOrGetModule(config, WalkConfigGroup.class);
        var cycling = ConfigUtils.addOrGetModule(config, BikeConfigGroup.class);
        walking.getPrecomputed().setFile("missing.csv"); cycling.getPrecomputed().setFile("missing-bike.csv");
        new PrecomputedRoutes(ScenarioUtils.createScenario(config)); // Non-file types must not open these paths.
        walking.setType(WalkConfigGroup.Type.precomputed);
        cycling.setType(BikeConfigGroup.Type.precomputed); cycling.getPrecomputed().setRouted(true);
        var file = temporary.newFile("config.xml"); ConfigUtils.writeConfig(config, file.toString());
        var restored = ConfigUtils.loadConfig(file.toString(), new WalkConfigGroup(), new BikeConfigGroup());
        var copy = ConfigUtils.addOrGetModule(restored, WalkConfigGroup.class);
        assertTrue(copy.isPrecomputed()); assertEquals("missing.csv", copy.getPrecomputed().getFile());
        assertTrue(ConfigUtils.addOrGetModule(restored, BikeConfigGroup.class).getPrecomputed().isRouted());
        assertTrue(configurator.getModules(config).stream().anyMatch(module -> module instanceof BikeModule));
    }

    @Test public void controllerBindingsUseImportedWalkAndLazyNetworkBikeRoutes() throws Exception {
        var scenario = scenario(HEADER + "p,0,home,work,900,180\n", false);
        var config = scenario.getConfig(); config.routing().setNetworkModes(Set.of("bike"));
        config.qsim().setMainModes(Set.of("bike"));
        var teleported = config.routing().getTeleportedModeParams(); teleported.remove("bike");
        config.routing().clearTeleportedModeParams(); teleported.values().forEach(config.routing()::addTeleportedModeParams);
        config.routing().setAccessEgressType(org.matsim.core.config.groups.RoutingConfigGroup.AccessEgressType.none);
        config.controller().setOutputDirectory(temporary.newFolder("output").toString());
        var network = scenario.getNetwork();
        for (int i = 0; i < 3; i++) NetworkUtils.createAndAddNode(network, Id.createNodeId(i), new Coord(i * 100, 0));
        for (int i = 0; i < 3; i++) {
            var link = NetworkUtils.createAndAddLink(network, Id.createLinkId("l" + i), network.getNodes().get(Id.createNodeId(i)),
                    network.getNodes().get(Id.createNodeId((i + 1) % 3)), 100, 10, 1000, 1);
            link.setAllowedModes(Set.of("bike"));
        }
        var controller = new Controler(scenario);
        controller.addOverridingModule(new WalkModule());
        controller.addOverridingModule(new PrecomputedDataModule());
        controller.addOverridingModule(new BikeModule());
        controller.addOverridingModule(new AbstractModule() {
            @Override public void install() {
                addTravelTimeBinding("bike").toInstance((link, time, person, vehicle) -> link.getLength() / 4);
                addTravelDisutilityFactoryBinding("bike").toInstance(new org.matsim.core.router.costcalculators.OnlyTimeDependentTravelDisutilityFactory());
            }
        });
        var injector = controller.getInjector();
        var router = injector.getInstance(TripRouter.class);
        var request = request("p", "0", "home", "work", 100);
        for (String mode : List.of("walk", "bike")) {
            var leg = (Leg) router.calcRoute(mode, request.getFromFacility(), request.getToFacility(), 100,
                    request.getPerson(), request.getAttributes()).getFirst();
            assertEquals(900, leg.getRoute().getDistance(), 0); assertEquals(180, leg.getTravelTime().seconds(), 0);
            assertEquals(mode.equals("bike"), leg.getRoute() instanceof NetworkRoute);
        }
        // MATSim car/bike routers pass these link-coordinate wrappers to the walking router for access/egress.
        var accessLink = FacilitiesUtils.wrapLinkAndCoord(network.getLinks().get(Id.createLinkId("l0")), new Coord(50, 30));
        var egressLink = FacilitiesUtils.wrapLinkAndCoord(network.getLinks().get(Id.createLinkId("l2")), new Coord(70, 40));
        var ordinaryWalk = DefaultRoutingModules.createTeleportationRouter("walk", scenario,
                config.routing().getOrCreateModeRoutingParams("walk"));
        for (var endpoints : List.of(List.of(request.getFromFacility(), accessLink), List.of(egressLink, request.getToFacility()))) {
            var accessRequest = DefaultRoutingRequest.of(endpoints.get(0), endpoints.get(1), 100,
                    request.getPerson(), request.getAttributes());
            var expected = (Leg) ordinaryWalk.calcRoute(accessRequest).getFirst();
            var actual = (Leg) router.calcRoute("walk", endpoints.get(0), endpoints.get(1), 100,
                    request.getPerson(), request.getAttributes()).getFirst();
            assertFalse(actual.getRoute() instanceof NetworkRoute);
            assertNull(actual.getAttributes().getAttribute(PrecomputedRoutes.PRECOMPUTED));
            assertEquals(expected.getRoute().getDistance(), actual.getRoute().getDistance(), 0);
            assertEquals(expected.getTravelTime().seconds(), actual.getTravelTime().seconds(), 0);
        }
        assertSame(injector.getInstance(PrecomputedRoutes.class), injector.getInstance(PrecomputedRoutes.class));
    }

    @Test public void independentTablesHandleUnsortedRowsSparseAndTextKeys() throws Exception {
        var scenario = scenario(HEADER + "a,1,f,g,11,21\nb,01,f,g,12,22\na,0,g,h,13,23\n"
                + "b,1,f,g,14,24\nb,9000000000,f,g,15,25\nb,\"x,y\",f,g,16,26\n", true);
        var bike = temporary.newFile("bike.csv");
        Files.writeString(bike.toPath(), "\uFEFFtravel_time_s,extra,distance_m,origin_facility_id,destination_facility_id,trip_id,person_id\n"
                + "52027.79602823432,ignored,15608.338808470296,f,h,1,a\n0,,0,f,g,0,c\n");
        ConfigUtils.addOrGetModule(scenario.getConfig(), BikeConfigGroup.class).getPrecomputed().setFile(bike.getName());
        var data = new PrecomputedRoutes(scenario);
        var walk = PrecomputedRouting.teleportation("walk", data, () -> { throw new AssertionError(); });
        for (String[] row : new String[][] {{"a","1","21"}, {"b","01","22"}, {"b","1","24"},
                {"b","9000000000","25"}, {"b","x,y","26"}}) {
            var leg = (Leg) walk.calcRoute(request(row[0], row[1], "f", "g", 0)).getFirst();
            assertEquals(Double.parseDouble(row[2]), leg.getTravelTime().seconds(), 0);
        }
        assertEquals(23, ((Leg) walk.calcRoute(request("a", "0", "g", "h", 0)).getFirst()).getTravelTime().seconds(), 0);
        assertEquals(-1, data.find("walk", request("a", "01", "f", "g", 0)));
        assertEquals(-1, data.find("walk", request("c", "0", "f", "g", 0)));
        assertEquals(-1, data.find("bike", request("a", "1", "f", "g", 0)));
        var router = PrecomputedRouting.teleportation("bike", data, () -> { throw new AssertionError(); });
        var longTrip = (Leg) router.calcRoute(request("a", "1", "f", "h", 0)).getFirst();
        assertEquals((float) 52027.79602823432, longTrip.getTravelTime().seconds(), 0);
        assertEquals((float) 15608.338808470296, longTrip.getRoute().getDistance(), 0);
        assertEquals(0, ((Leg) router.calcRoute(request("c", "0", "f", "g", 0)).getFirst()).getTravelTime().seconds(), 0);
    }

    @Test public void missingBikeMetricsUseFullTripTeleportationEvenWithNetworkLinks() throws Exception {
        var scenario = scenario(HEADER + "p,0,home,elsewhere,1,2\n", false);
        var config = scenario.getConfig();
        var bike = ConfigUtils.addOrGetModule(config, BikeConfigGroup.class);
        bike.getPrecomputed().setRouted(true);
        bike.getTeleportation().setDistanceFactor(1.6);
        bike.getTeleportation().setSpeed(3);
        ActiveModeRouting.prepareConfig(config);
        var data = new PrecomputedRoutes(scenario);
        var router = cachedRouter(new PrecomputedBikeRoutes(data), new AtomicInteger(), TestPrecomputedRouting::networkItinerary);
        var req = request("p", "0", "home", "work", 100);
        var end = FacilitiesUtils.createActivityFacilities().getFactory().createActivityFacility(
                Id.create("work", ActivityFacility.class), new Coord(350, 400), Id.createLinkId("l2"));
        var legs = TripStructureUtils.getLegs(router.calcRoute(DefaultRoutingRequest.of(req.getFromFacility(), end,
                100, req.getPerson(), req.getAttributes())));
        assertEquals(10, legs.getFirst().getTravelTime().seconds(), 0);
        var leg = legs.getLast();
        assertEquals(800, leg.getRoute().getDistance(), 0);
        assertEquals(266, leg.getTravelTime().seconds(), 0);
        assertEquals(266, leg.getRoute().getTravelTime().seconds(), 0);
        assertNull(leg.getAttributes().getAttribute(PrecomputedRoutes.PRECOMPUTED));
        assertEquals(List.of(Id.createLinkId("l1")), ((NetworkRoute) leg.getRoute()).getLinkIds());
    }

    @Test public void refreshesExistingInputLegsWithoutChangingTheirRoutesOrAccessWalks() throws Exception {
        var scenario = scenario(HEADER + "p,0,home,work,101,201\np,1,work,home,102,202\n", false);
        var population = scenario.getPopulation();
        var person = population.getFactory().createPerson(Id.createPersonId("p"));
        var plan = population.getFactory().createPlan();
        var home = facility("home", "l0");
        var work = facility("work", "l2");
        scenario.getActivityFacilities().addActivityFacility(home);
        scenario.getActivityFacilities().addActivityFacility(work);
        plan.addActivity(PopulationUtils.createActivityFromFacilityId("home", home.getId()));
        var chain = networkItinerary();
        var access = (Leg) chain.getFirst();
        var bike = (Leg) chain.getLast();
        var route = bike.getRoute();
        plan.addLeg(access);
        plan.addActivity((Activity) chain.get(1));
        plan.addLeg(bike);
        plan.addActivity(PopulationUtils.createActivityFromFacilityId("work", work.getId()));
        var walk = PopulationUtils.createLeg("walk");
        walk.setRoute(RouteUtils.createGenericRouteImpl(work.getLinkId(), home.getLinkId()));
        walk.setTravelTime(1000);
        plan.addLeg(walk);
        plan.addActivity(PopulationUtils.createActivityFromFacilityId("home", home.getId()));
        person.addPlan(plan);
        population.addPerson(person);
        new PrecomputedRoutes(scenario);
        assertSame(route, bike.getRoute());
        assertEquals(101, route.getDistance(), 0);
        assertEquals(201, bike.getTravelTime().seconds(), 0);
        assertEquals(10, access.getTravelTime().seconds(), 0);
        assertEquals(102, walk.getRoute().getDistance(), 0);
        assertEquals(202, walk.getTravelTime().seconds(), 0);
    }

    @Test public void cachedLinksSurviveMatSimAccessAndEgressAndChangedEndpoints() throws Exception {
        var scenario = scenario(HEADER + "p,0,home,work,1250,300.5\n", false);
        var config = scenario.getConfig();
        ConfigUtils.addOrGetModule(config, BikeConfigGroup.class).getPrecomputed().setRouted(true);
        ActiveModeRouting.prepareConfig(config);
        config.routing().setAccessEgressType(org.matsim.core.config.groups.RoutingConfigGroup.AccessEgressType.accessEgressModeToLink);
        var network = scenario.getNetwork();
        for (int i = 0; i < 5; i++) NetworkUtils.createAndAddNode(network, Id.createNodeId(i), new Coord(i * 100, 0));
        for (int i = 0; i < 4; i++) {
            var link = NetworkUtils.createAndAddLink(network, Id.createLinkId("l" + i), network.getNodes().get(Id.createNodeId(i)),
                    network.getNodes().get(Id.createNodeId(i + 1)), 100, 10, 1000, 1);
            link.setAllowedModes(Set.of("bike"));
        }
        var data = new PrecomputedRoutes(scenario);
        var choose = new MultimodalLinkChooser() {
            @Override public Link decideAccessLink(RoutingRequest request, String mode, Network net) {
                return net.getLinks().get(request.getFromFacility().getLinkId());
            }
            @Override public Link decideEgressLink(RoutingRequest request, String mode, Network net) {
                return net.getLinks().get(request.getToFacility().getLinkId());
            }
        };
        var walk = PrecomputedRouting.teleportation("walk", data, () -> DefaultRoutingModules.createTeleportationRouter(
                "walk", scenario, config.routing().getTeleportedModeParams().get("walk")));
        var searches = new AtomicInteger();
        var router = new PrecomputedBikeRoutes(data).wrap(factory ->
                DefaultRoutingModules.createAccessEgressNetworkRouter("bike",
                        factory.createPathCalculator(network, null, null), scenario, network, walk,
                        TimeInterpretation.create(config), choose),
                (net, costs, times) -> (from, to, time, person, vehicle) -> {
                    searches.incrementAndGet();
                    var links = new ArrayList<Link>();
                    links.add(net.getLinks().get(Id.createLinkId("l1")));
                    if (to.getId().equals(Id.createNodeId(3))) links.add(net.getLinks().get(Id.createLinkId("l2")));
                    return new Path(List.of(from, to), links, 66, 77);
                });
        var req = request("p", "0", "home", "work", 500);
        var vehicles = scenario.getVehicles();
        var type = vehicles.getFactory().createVehicleType(Id.create("bike", VehicleType.class));
        type.setNetworkMode("bike");
        vehicles.addVehicleType(type);
        var vehicleId = Id.createVehicleId("p:bike");
        vehicles.addVehicle(vehicles.getFactory().createVehicle(vehicleId, type));
        VehicleUtils.insertVehicleIdsIntoAttributes(req.getPerson(), Map.of("bike", vehicleId));
        var start = FacilitiesUtils.createActivityFacilities().getFactory().createActivityFacility(
                Id.create("home", ActivityFacility.class), new Coord(50, 40), Id.createLinkId("l0"));
        for (int i = 0; i < 4; i++) {
            int last = i < 2 ? 2 : 3;
            var end = FacilitiesUtils.createActivityFacilities().getFactory().createActivityFacility(
                    Id.create("work", ActivityFacility.class), new Coord(last * 100 + 50, 50), Id.createLinkId("l" + last));
            double departure = 500 + i * 100;
            var legs = TripStructureUtils.getLegs(router.calcRoute(DefaultRoutingRequest.of(start, end,
                    departure, req.getPerson(), req.getAttributes())));
            assertEquals(3, legs.size());
            var bike = legs.get(1);
            var route = (NetworkRoute) bike.getRoute();
            assertEquals(77, route.getTravelCost(), 0);
            assertEquals(vehicleId, route.getVehicleId());
            assertEquals(1250, route.getDistance(), 0);
            assertEquals(300.5, bike.getTravelTime().seconds(), 0);
            assertEquals(last == 2 ? List.of(Id.createLinkId("l1")) : List.of(Id.createLinkId("l1"), Id.createLinkId("l2")),
                    route.getLinkIds());
            assertEquals(departure + legs.getFirst().getTravelTime().seconds() + 300.5,
                    legs.getLast().getDepartureTime().seconds(), 0);
            assertEquals(1 + i / 2, searches.get());
        }
    }

    @Test public void staleWalkAndBikeMetricsFallBackToTheirOwnTeleportationSettings() throws Exception {
        var scenario = scenario(HEADER, false);
        var config = scenario.getConfig();
        var walk = ConfigUtils.addOrGetModule(config, WalkConfigGroup.class).getTeleportation();
        walk.setSpeed(1.5);
        walk.setDistanceFactor(1.2);
        var bike = ConfigUtils.addOrGetModule(config, BikeConfigGroup.class).getTeleportation();
        bike.setSpeed(4);
        bike.setDistanceFactor(1.6);
        ActiveModeRouting.prepareConfig(config);
        var factory = scenario.getPopulation().getFactory();
        var person = factory.createPerson(Id.createPersonId("fallback"));
        var plan = factory.createPlan();
        plan.addActivity(factory.createActivityFromCoord("home", new Coord(0, 0)));
        for (String mode : List.of("walk", "bike")) {
            var leg = factory.createLeg(mode);
            leg.setRoute(RouteUtils.createGenericRouteImpl(Id.createLinkId("l0"), Id.createLinkId("l2")));
            leg.setTravelTime(9999);
            leg.getAttributes().putAttribute(PrecomputedRoutes.PRECOMPUTED, true);
            plan.addLeg(leg);
            plan.addActivity(factory.createActivityFromCoord("work",
                    mode.equals("walk") ? new Coord(300, 400) : new Coord(0, 0)));
        }
        person.addPlan(plan);
        scenario.getPopulation().addPerson(person);
        new PrecomputedRoutes(scenario);
        var legs = TripStructureUtils.getLegs(plan);
        assertEquals(600, legs.getFirst().getRoute().getDistance(), 0);
        assertEquals(400, legs.getFirst().getTravelTime().seconds(), 0);
        assertEquals(800, legs.getLast().getRoute().getDistance(), 0);
        assertEquals(200, legs.getLast().getTravelTime().seconds(), 0);
        for (Leg leg : legs) assertNull(leg.getAttributes().getAttribute(PrecomputedRoutes.PRECOMPUTED));
    }
}
