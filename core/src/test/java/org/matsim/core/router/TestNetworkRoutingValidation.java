package org.matsim.core.router;

import static org.junit.Assert.*;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.Executors;
import org.eqasim.core.components.routing.speedy.MemoryEfficientRoutingModule;
import org.eqasim.core.scenario.cutter.network.CutterRouteValidator;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.matsim.api.core.v01.Coord;
import org.matsim.api.core.v01.Id;
import org.matsim.api.core.v01.Scenario;
import org.matsim.api.core.v01.network.Link;
import org.matsim.api.core.v01.population.Leg;
import org.matsim.core.config.ConfigUtils;
import org.matsim.core.config.groups.ControllerConfigGroup.RoutingAlgorithmType;
import org.matsim.core.config.groups.RoutingConfigGroup.AccessEgressType;
import org.matsim.core.controler.AbstractModule;
import org.matsim.core.controler.Controler;
import org.matsim.core.network.NetworkUtils;
import org.matsim.core.population.routes.NetworkRoute;
import org.matsim.core.router.costcalculators.OnlyTimeDependentTravelDisutility;
import org.matsim.core.scenario.ScenarioUtils;
import org.matsim.core.trafficmonitoring.FreeSpeedTravelTime;
import org.matsim.vehicles.VehicleUtils;

public class TestNetworkRoutingValidation {
    @Rule public TemporaryFolder temporary = new TemporaryFolder();
    private static final List<String> MODES = List.of("car", "car_passenger", "truck", "bike", "service");

    private Scenario scenario(Set<String> modes) throws Exception {
        var config = ConfigUtils.createConfig(); config.transit().setUseTransit(false);
        config.routing().setNetworkModes(modes); config.routing().setAccessEgressType(AccessEgressType.none);
        config.controller().setRoutingAlgorithmType(RoutingAlgorithmType.SpeedyALT);
        config.controller().setOutputDirectory(temporary.newFolder().toString());
        for (String mode : modes) {
            config.routing().removeTeleportedModeParams(mode);
            config.scoring().getOrCreateModeParams(mode);
        }
        var s = ScenarioUtils.createScenario(config);
        int x = 0;
        for (String id : List.of("a", "b", "c", "d", "x"))
            NetworkUtils.createAndAddNode(s.getNetwork(), Id.createNodeId(id), new Coord(x++ * 100, 0));
        link(s, "start", "a", "b", 100, modes); link(s, "via", "b", "c", 100, modes);
        link(s, "destination", "c", "d", 100, modes); link(s, "reverse", "c", "b", 100, modes);
        link(s, "alternative1", "b", "x", 1000, modes); link(s, "alternative2", "x", "c", 1000, modes);
        link(s, "return", "d", "a", 100, modes);
        for (String mode : modes) {
            if (!mode.equals("service")) {
                NetworkUtils.addDisallowedNextLinks(get(s, "start"), mode,
                        List.of(Id.createLinkId("via"), Id.createLinkId("destination")));
                NetworkUtils.addDisallowedNextLinks(get(s, "via"), mode, List.of(Id.createLinkId("reverse")));
            }
            var type = VehicleUtils.createVehicleType(Id.createVehicleTypeId(mode)); type.setNetworkMode(mode);
            s.getVehicles().addVehicleType(type);
            s.getVehicles().addVehicle(VehicleUtils.createVehicle(Id.createVehicleId(mode), type));
        }
        return s;
    }

    private void link(Scenario s, String id, String from, String to, double length, Set<String> modes) {
        var n = s.getNetwork();
        NetworkUtils.createAndAddLink(n, Id.createLinkId(id), n.getNodes().get(Id.createNodeId(from)),
                n.getNodes().get(Id.createNodeId(to)), length, 10, 2000, 1).setAllowedModes(modes);
    }
    private Link get(Scenario s, String id) { return s.getNetwork().getLinks().get(Id.createLinkId(id)); }
    private Controler controller(Scenario s) {
        var controller = new Controler(s); controller.addOverridingModule(new MemoryEfficientRoutingModule()); return controller;
    }

    private NetworkRoute route(Scenario s, TripRouter router, String routingMode, String vehicleMode) {
        var factory = s.getActivityFacilities().getFactory();
        var from = factory.createActivityFacility(Id.create("from", org.matsim.facilities.ActivityFacility.class),
                get(s, "start").getCoord(), get(s, "start").getId());
        var to = factory.createActivityFacility(Id.create("to", org.matsim.facilities.ActivityFacility.class),
                get(s, "destination").getCoord(), get(s, "destination").getId());
        var person = s.getPopulation().getFactory().createPerson(Id.createPersonId("probe:" + routingMode));
        VehicleUtils.insertVehicleIdsIntoAttributes(person, Map.of(vehicleMode, Id.createVehicleId(vehicleMode)));
        var result = router.calcRoute(routingMode, from, to, 0, person, new org.matsim.utils.objectattributes.attributable.AttributesImpl());
        return (NetworkRoute) result.stream().filter(e -> e instanceof Leg leg && leg.getMode().equals(vehicleMode))
                .map(e -> ((Leg) e).getRoute()).findFirst().orElseThrow();
    }

    private void assertRestrictions(SingleModeNetworksCache cache, Set<String> modes) {
        for (String mode : modes) if (!mode.equals("service")) {
            var start = cache.getOrCreateSingleModeNetwork(mode).getLinks().get(Id.createLinkId("start"));
            assertEquals(mode, List.of(List.of(Id.createLinkId("via"), Id.createLinkId("destination"))),
                    NetworkUtils.getDisallowedNextLinks(start).getDisallowedLinkSequences(mode));
        }
    }

    @Test public void validationPreservesMultiLinkRestrictionsForEveryNetworkMode() throws Exception {
        var modes = Set.copyOf(MODES); var s = scenario(modes);
        var injector = controller(s).getInjector(); var cache = injector.getInstance(SingleModeNetworksCache.class);
        assertRestrictions(cache, modes);
        var router = injector.getInstance(TripRouter.class);
        assertRestrictions(cache, modes);
        for (String mode : MODES) {
            var route = route(s, router, mode, mode);
            assertEquals(mode, mode.equals("service") ? List.of(Id.createLinkId("via"))
                    : List.of(Id.createLinkId("alternative1"), Id.createLinkId("alternative2")), route.getLinkIds());
            var p = s.getPopulation().getFactory().createPerson(Id.createPersonId(mode)); var plan = s.getPopulation().getFactory().createPlan();
            var leg = s.getPopulation().getFactory().createLeg(mode); leg.setRoute(route); plan.addLeg(leg); p.addPlan(plan);
            s.getPopulation().addPerson(p);
        }
        CutterRouteValidator.check(s, modes);
    }

    @Test public void concurrentRouterCreationDoesNotChangeRestrictionData() throws Exception {
        var modes = Set.of("car", "car_passenger", "truck", "bike"); var s = scenario(modes);
        var injector = controller(s).getInjector();
        try (var workers = Executors.newFixedThreadPool(8)) {
            var tasks = new java.util.ArrayList<java.util.concurrent.Callable<Boolean>>();
            for (int i = 0; i < 16; i++) tasks.add(() -> {
                var router = injector.getInstance(TripRouter.class);
                for (String mode : modes) assertEquals(List.of(Id.createLinkId("alternative1"), Id.createLinkId("alternative2")),
                        route(s, router, mode, mode).getLinkIds());
                return true;
            });
            for (var result : workers.invokeAll(tasks)) assertTrue(result.get());
        }
        assertRestrictions(injector.getInstance(SingleModeNetworksCache.class), modes);
    }

    @Test public void disconnectedNetworkStillFailsWithoutMutatingTheCachedNetwork() throws Exception {
        for (String mode : MODES) {
            var s = scenario(Set.of(mode));
            NetworkUtils.createAndAddNode(s.getNetwork(), Id.createNodeId("dead"), new Coord(1000, 0));
            link(s, "dead_end", "a", "dead", 100, Set.of(mode));
            var injector = controller(s).getInjector(); var cache = injector.getInstance(SingleModeNetworksCache.class);
            var before = Set.copyOf(cache.getOrCreateSingleModeNetwork(mode).getLinks().keySet());
            var failure = assertThrows(RuntimeException.class, () -> injector.getInstance(TripRouter.class));
            assertTrue(failure.toString(), failure.toString().contains("Network for mode '" + mode + "' has unreachable"));
            assertEquals(before, cache.getOrCreateSingleModeNetwork(mode).getLinks().keySet());
        }
    }

    @Test public void routingAliasChecksThePhysicalNetworkMode() throws Exception {
        var s = scenario(Set.of("car")); var controller = controller(s);
        controller.addOverridingModule(new AbstractModule() {
            @Override public void install() {
                addRoutingModuleBinding("car_peak").toProvider(new NetworkRoutingProvider("car", "car_peak"));
                addTravelTimeBinding("car_peak").toInstance(new FreeSpeedTravelTime());
                addTravelDisutilityFactoryBinding("car_peak").toInstance(OnlyTimeDependentTravelDisutility::new);
            }
        });
        var injector = controller.getInjector();
        assertEquals(List.of(Id.createLinkId("alternative1"), Id.createLinkId("alternative2")),
                route(s, injector.getInstance(TripRouter.class), "car_peak", "car").getLinkIds());
        assertRestrictions(injector.getInstance(SingleModeNetworksCache.class), Set.of("car"));
    }
}
