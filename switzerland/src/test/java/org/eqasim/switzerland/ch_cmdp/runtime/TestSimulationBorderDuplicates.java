package org.eqasim.switzerland.ch_cmdp.runtime;

import static org.junit.Assert.*;

import java.util.List;
import java.util.Map;
import java.util.Set;

import org.eqasim.core.components.routing.speedy.MemoryEfficientRoutingModule;
import org.eqasim.core.components.routing.speedy.MemoryEfficientSpeedyALTFactory;
import org.eqasim.core.components.travel_time.FloatTravelTimeModule;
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
import org.matsim.core.controler.Controler;
import org.matsim.core.controler.OutputDirectoryHierarchy.OverwriteFileSetting;
import org.matsim.core.network.NetworkUtils;
import org.matsim.core.population.routes.NetworkRoute;
import org.matsim.core.router.TripRouter;
import org.matsim.core.router.util.LeastCostPathCalculatorFactory;
import org.matsim.core.scenario.ScenarioUtils;
import org.matsim.facilities.Facility;
import org.matsim.vehicles.VehicleUtils;

public class TestSimulationBorderDuplicates {
    @Rule public TemporaryFolder temporary = new TemporaryFolder();
    private static final String IN = "borderEndpoint:in:original:123:part";
    private static final String OUT = "borderEndpoint:out:original:456:part";

    private Scenario scenario(boolean terminals, AccessEgressType access) throws Exception {
        var config = ConfigUtils.createConfig();
        config.transit().setUseTransit(false);
        config.routing().setNetworkModes(Set.of("car"));
        config.routing().setAccessEgressType(access);
        config.controller().setRoutingAlgorithmType(RoutingAlgorithmType.SpeedyALT);
        config.controller().setOutputDirectory(temporary.newFolder().toString());
        config.controller().setOverwriteFileSetting(OverwriteFileSetting.overwriteExistingFiles);
        var scenario = ScenarioUtils.createScenario(config);
        for (String id : List.of("a", "b", "c", "entry", "exit")) {
            var coord = switch (id) {
                case "a" -> new Coord(100, 0); case "b" -> new Coord(200, 0);
                case "c" -> new Coord(150, 100); case "entry" -> new Coord(0, 0);
                default -> new Coord(300, 0);
            };
            NetworkUtils.createAndAddNode(scenario.getNetwork(), Id.createNodeId(id), coord);
        }
        for (String pair : List.of("ab", "ba", "ac", "ca", "bc", "cb"))
            link(scenario, pair, pair.substring(0, 1), pair.substring(1), "car", "bike");
        if (terminals) {
            link(scenario, IN, "entry", "a", "car"); link(scenario, OUT, "b", "exit", "car");
            // Force a detour after entering: terminal support must retain the real turn restrictions.
            NetworkUtils.getOrCreateDisallowedNextLinks(scenario.getNetwork().getLinks().get(Id.createLinkId(IN)))
                    .addDisallowedLinkSequence("car", List.of(Id.createLinkId("ab")));
            org.eqasim.core.scenario.cutter.network.BorderEndpointDuplicator.run(scenario.getNetwork());
        }
        return scenario;
    }

    private Link link(Scenario scenario, String id, String from, String to, String... modes) {
        var network = scenario.getNetwork();
        var link = NetworkUtils.createAndAddLink(network, Id.createLinkId(id), network.getNodes().get(Id.createNodeId(from)),
                network.getNodes().get(Id.createNodeId(to)), 100, 10, 2000, 1);
        link.setAllowedModes(Set.of(modes)); return link;
    }

    private Controler controller(Scenario scenario) {
        var controller = new Controler(scenario);
        controller.addOverridingModule(new FloatTravelTimeModule());
        controller.addOverridingModule(new MemoryEfficientRoutingModule());
        return controller;
    }

    private Facility facility(Scenario scenario, String id, String linkId) {
        var link = scenario.getNetwork().getLinks().get(Id.createLinkId(linkId));
        return scenario.getActivityFacilities().getFactory().createActivityFacility(
                Id.create(id, org.matsim.facilities.ActivityFacility.class), link.getCoord(), link.getId());
    }

    @Test public void routesFromEntranceToExitWithOptimizedFactoryAndExistingTurnRestrictions() throws Exception {
        for (var access : List.of(AccessEgressType.none, AccessEgressType.accessEgressModeToLink)) {
            var scenario = scenario(true, access);
            var consistency = scenario.getConfig().routing().getNetworkRouteConsistencyCheck();
            var person = scenario.getPopulation().getFactory().createPerson(Id.createPersonId("traveller"));
            var type = VehicleUtils.createVehicleType(Id.createVehicleTypeId("car")); type.setNetworkMode("car");
            scenario.getVehicles().addVehicleType(type);
            var car = VehicleUtils.createVehicle(Id.createVehicleId("traveller:car"), type);
            scenario.getVehicles().addVehicle(car);
            VehicleUtils.insertVehicleIdsIntoAttributes(person, Map.of("car", car.getId()));
            var injector = controller(scenario).getInjector();
            assertTrue(injector.getInstance(LeastCostPathCalculatorFactory.class) instanceof MemoryEfficientSpeedyALTFactory);
            var times = injector.getInstance(com.google.inject.Key.get(
                    new com.google.inject.TypeLiteral<Map<String, org.matsim.core.router.util.TravelTime>>() { }));
            assertSame(injector.getInstance(FloatTravelTimeModule.Registry.class).get("car").getLinkTravelTimes(), times.get("car"));
            var routed = injector.getInstance(TripRouter.class).calcRoute("car", facility(scenario, "from", IN),
                    facility(scenario, "to", OUT), 100, person, new org.matsim.utils.objectattributes.attributable.AttributesImpl());
            var route = (NetworkRoute) routed.stream().filter(e -> e instanceof Leg leg && leg.getMode().equals("car"))
                    .map(e -> ((Leg) e).getRoute()).findFirst().orElseThrow();
            assertEquals(Id.createLinkId(IN), route.getStartLinkId());
            assertEquals(Id.createLinkId(OUT), route.getEndLinkId());
            assertEquals(List.of(Id.createLinkId("ac"), Id.createLinkId("cb")), route.getLinkIds());
            assertEquals(consistency, scenario.getConfig().routing().getNetworkRouteConsistencyCheck());
            assertEquals(Set.of("car"), scenario.getNetwork().getLinks().get(Id.createLinkId(IN)).getAllowedModes());
            assertEquals(Set.of("car"), scenario.getNetwork().getLinks().get(Id.createLinkId(OUT)).getAllowedModes());
        }
    }

    @Test public void invalidOrdinaryLinksStillFailWithBorderConnectors() throws Exception {
        var scenario = scenario(true, AccessEgressType.none);
        NetworkUtils.createAndAddNode(scenario.getNetwork(), Id.createNodeId("dead"), new Coord(500, 0));
        link(scenario, "ordinary_dead_end", "a", "dead", "car");
        var failure = assertThrows(RuntimeException.class, () -> controller(scenario).getInjector().getInstance(TripRouter.class));
        assertTrue(failure.toString(), failure.toString().contains("Network for mode 'car' has unreachable"));
    }

    @Test public void unreachableEntranceStillFails() throws Exception {
        var scenario = scenario(true, AccessEgressType.none);
        var restrictions = NetworkUtils.getOrCreateDisallowedNextLinks(scenario.getNetwork().getLinks().get(Id.createLinkId(IN)));
        restrictions.addDisallowedLinkSequence("car", List.of(Id.createLinkId("ac")));
        var failure = assertThrows(RuntimeException.class, () -> controller(scenario).getInjector().getInstance(TripRouter.class));
        assertTrue(failure.toString(), failure.toString().contains("Network for mode 'car' has unreachable"));
    }

    @Test public void ordinaryNetworksKeepStandardRoutingAndConnectivityChecks() throws Exception {
        var scenario = scenario(false, AccessEgressType.none);
        assertNotNull(controller(scenario).getInjector().getInstance(TripRouter.class));
        var broken = scenario(false, AccessEgressType.none);
        NetworkUtils.createAndAddNode(broken.getNetwork(), Id.createNodeId("dead"), new Coord(500, 0));
        link(broken, "ordinary_dead_end", "a", "dead", "car");
        var failure = assertThrows(RuntimeException.class, () -> controller(broken).getInjector().getInstance(TripRouter.class));
        assertTrue(failure.toString(), failure.toString().contains("Network for mode 'car' has unreachable"));
    }
}
