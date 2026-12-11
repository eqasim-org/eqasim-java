package org.eqasim.switzerland.ch_cmdp.routing.precomputed;

import static org.junit.Assert.*;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.zip.GZIPOutputStream;
import org.eqasim.switzerland.ch_cmdp.SwitzerlandConfigurator;
import org.eqasim.switzerland.ch_cmdp.routing.bike.*;
import org.eqasim.switzerland.ch_cmdp.routing.walk.WalkConfigGroup;
import org.eqasim.switzerland.ch_cmdp.memory.ScenarioAttributeCleaner;
import org.eqasim.switzerland.ch_cmdp.mode_choice.utilities.predictors.SwissBikePredictor;
import org.eqasim.switzerland.ch_cmdp.routing.walk.WalkModule;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.matsim.api.core.v01.*;
import org.matsim.api.core.v01.population.*;
import org.matsim.core.config.*;
import org.matsim.core.controler.AbstractModule;
import org.matsim.core.controler.Controler;
import org.matsim.core.network.NetworkUtils;
import org.matsim.core.population.PopulationUtils;
import org.matsim.core.population.routes.NetworkRoute;
import org.matsim.core.population.routes.RouteUtils;
import org.matsim.core.router.*;
import org.matsim.core.scenario.ScenarioUtils;
import org.matsim.facilities.*;
import org.matsim.utils.objectattributes.attributable.AttributesImpl;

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
            var router = new PrecomputedRouting(mode, false, data, null, () -> { throw new AssertionError("No delegate needed"); });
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
        var router = new PrecomputedRouting("walk", false, data, null, () -> {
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

    @Test public void sharesOneLazyPathAcrossWorkersAndKeepsFullTripMetricsAndFreshObjects() throws Exception {
        var data = new PrecomputedRoutes(scenario(HEADER + "p,0,home,work,1200,250\nq,0,home,work,1200,250\n", false));
        var cache = new PrecomputedBikeRoutes(data);
        var calls = new AtomicInteger();
        var pool = Executors.newFixedThreadPool(8);
        try {
            var jobs = new ArrayList<Callable<List<? extends PlanElement>>>();
            for (int i = 0; i < 100; i++) {
                double departure = 1000 + i;
                jobs.add(() -> cache.wrap(() -> request -> { calls.incrementAndGet(); return networkItinerary(); })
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
                assertEquals(250, access.getTravelTime().seconds() + bike.getTravelTime().seconds(), 0);
                assertEquals(1200, access.getRoute().getDistance() + route.getDistance(), 0);
                assertEquals(1010 + i, stage.getStartTime().seconds(), 0);
                assertEquals(1010 + i, bike.getDepartureTime().seconds(), 0);
                assertEquals(250.0 / 60, new SwissBikePredictor().predict(null, null, elements).travelTime_min, 1e-12);
            }
            var first = (Leg) futures.getFirst().get().getLast();
            first.getRoute().setDistance(0); ((NetworkRoute) first.getRoute()).setLinkIds(Id.createLinkId("bad"), List.of(), Id.createLinkId("bad"));
            var second = (NetworkRoute) ((Leg) futures.get(1).get().getLast()).getRoute();
            assertEquals(Id.createLinkId("l0"), second.getStartLinkId()); assertEquals(1180, second.getDistance(), 0);
            cache.wrap(() -> req -> { calls.incrementAndGet(); return networkItinerary(); })
                    .calcRoute(request("q", "0", "home", "work", 0));
            assertEquals(2, calls.get()); // Identical metrics for another person must not share the first person's route.
            // A new network context (e.g. final export after DSim) cannot inherit the old network's path cache.
            new PrecomputedBikeRoutes(data).wrap(() -> req -> { calls.incrementAndGet(); return networkItinerary(); })
                    .calcRoute(request("p", "0", "home", "work", 0));
            assertEquals(3, calls.get());
        } finally { pool.shutdownNow(); }
    }

    @Test public void capsAccessMetricsWhenImportedTotalsAreSmaller() throws Exception {
        var data = new PrecomputedRoutes(scenario(HEADER + "p,0,home,work,5,2\n", false));
        var elements = new PrecomputedBikeRoutes(data).wrap(() -> request -> networkItinerary())
                .calcRoute(request("p", "0", "home", "work", 10));
        var legs = TripStructureUtils.getLegs(elements);
        assertEquals(2, legs.stream().mapToDouble(leg -> leg.getTravelTime().seconds()).sum(), 0);
        assertEquals(5, legs.stream().mapToDouble(leg -> leg.getRoute().getDistance()).sum(), 0);
        assertEquals(0, legs.getLast().getTravelTime().seconds(), 0);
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
        assertSame(injector.getInstance(PrecomputedRoutes.class), injector.getInstance(PrecomputedRoutes.class));
    }
}
