package org.eqasim.switzerland.ch_cmdp.runtime;

import static org.junit.Assert.*;
import static org.mockito.Mockito.*;

import com.google.inject.Injector;
import java.util.List;
import java.util.Set;
import org.eqasim.core.components.traffic.CrossingPenalty;
import org.eqasim.switzerland.ch_cmdp.routing.precomputed.PrecomputedRoutes;
import org.eqasim.switzerland.ch_cmdp.routing.bike.BikeConfigGroup;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.matsim.api.core.v01.Coord;
import org.matsim.api.core.v01.Id;
import org.matsim.core.config.ConfigUtils;
import org.matsim.core.config.groups.RoutingConfigGroup.AccessEgressType;
import org.matsim.core.network.NetworkUtils;
import org.matsim.core.population.PopulationUtils;
import org.matsim.core.population.routes.NetworkRoute;
import org.matsim.core.population.routes.RouteUtils;
import org.matsim.core.router.*;
import org.matsim.core.scenario.ScenarioUtils;

public class TestExportBikeRouting {
    @Rule public TemporaryFolder temporary = new TemporaryFolder();

    @Test public void routesOnlyMissingBikeTripsWithAndWithoutAccessEgress() throws Exception {
        for (boolean precomputed : List.of(false, true))
        for (var access : List.of(AccessEgressType.none, AccessEgressType.accessEgressModeToLink)) {
            var live = ConfigUtils.createConfig();
            live.routing().setNetworkModes(Set.of("car"));
            var target = ConfigUtils.createConfig();
            target.global().setNumberOfThreads(2);
            target.routing().setNetworkModes(Set.of("car", "bike"));
            target.routing().setAccessEgressType(access);
            var scenario = ScenarioUtils.createScenario(live);
            var network = scenario.getNetwork();
            for (int i = 0; i < 4; i++) NetworkUtils.createAndAddNode(network, Id.createNodeId(i), new Coord(i * 100, 0));
            for (int i = 0; i < 3; i++) {
                var link = NetworkUtils.createAndAddLink(network, Id.createLinkId("l" + i),
                        network.getNodes().get(Id.createNodeId(i)), network.getNodes().get(Id.createNodeId(i + 1)),
                        100, 10, 1800, 1);
                link.setAllowedModes(Set.of("car", "bike"));
            }
            var factory = scenario.getPopulation().getFactory();
            var person = factory.createPerson(Id.createPersonId("p"));
            org.matsim.vehicles.VehicleUtils.insertVehicleIdsIntoAttributes(person,
                    java.util.Map.of("car", Id.createVehicleId("existing-car")));
            var plan = factory.createPlan();
            var home = factory.createActivityFromCoord("home", new Coord(20, 0));
            home.setLinkId(Id.createLinkId("l0")); home.setEndTime(0);
            var mid = factory.createActivityFromCoord("work", new Coord(80, 0));
            mid.setLinkId(Id.createLinkId("l0")); mid.setEndTime(100);
            var end = factory.createActivityFromCoord("home", new Coord(280, 0)); end.setLinkId(Id.createLinkId("l2"));
            var car = factory.createLeg("car"); car.setTravelTime(10);
            car.setRoute(RouteUtils.createLinkNetworkRouteImpl(home.getLinkId(), mid.getLinkId()));
            var bike = factory.createLeg("bike"); bike.setTravelTime(40);
            bike.setRoute(RouteUtils.createGenericRouteImpl(mid.getLinkId(), end.getLinkId()));
            TripStructureUtils.setRoutingMode(car, "car"); TripStructureUtils.setRoutingMode(bike, "bike");
            plan.addActivity(home); plan.addLeg(car); plan.addActivity(mid); plan.addLeg(bike); plan.addActivity(end);
            person.addPlan(plan); scenario.getPopulation().addPerson(person);
            var carRoute = car.getRoute();
            var services = mock(Injector.class);
            when(services.getInstance(CrossingPenalty.class)).thenReturn((link, now, vehicle) -> 0.0);
            var chooser = mock(MultimodalLinkChooser.class);
            when(chooser.decideAccessLink(any(), eq("bike"), any())).thenAnswer(call ->
                    ((org.matsim.api.core.v01.network.Network) call.getArgument(2)).getLinks()
                            .get(((RoutingRequest) call.getArgument(0)).getFromFacility().getLinkId()));
            when(chooser.decideEgressLink(any(), eq("bike"), any())).thenAnswer(call ->
                    ((org.matsim.api.core.v01.network.Network) call.getArgument(2)).getLinks()
                            .get(((RoutingRequest) call.getArgument(0)).getToFacility().getLinkId()));
            when(services.getInstance(MultimodalLinkChooser.class)).thenReturn(chooser);
            when(services.getProvider(TripRouter.class)).thenReturn(() -> new TripRouter.Builder(target)
                    .setRoutingModule("walk", DefaultRoutingModules.createTeleportationRouter("walk", scenario,
                            target.routing().getTeleportedModeParams().get("walk"))).build());
            if (precomputed) {
                mid.setFacilityId(Id.create("mid", org.matsim.facilities.ActivityFacility.class));
                end.setFacilityId(Id.create("end", org.matsim.facilities.ActivityFacility.class));
                var file = temporary.newFile().toPath();
                java.nio.file.Files.writeString(file,
                        "person_id,trip_id,origin_facility_id,destination_facility_id,distance_m,travel_time_s\np,1,mid,end,999,333\n");
                for (var config : List.of(live, target)) {
                    var settings = ConfigUtils.addOrGetModule(config, BikeConfigGroup.class);
                    settings.setType(BikeConfigGroup.Type.precomputed); settings.getPrecomputed().setRouted(true);
                    settings.getPrecomputed().setFile(file.toString());
                }
                when(services.getInstance(PrecomputedRoutes.class)).thenReturn(new PrecomputedRoutes(scenario));
            }
            ExportBikeRouting.run(scenario, target, () -> services);
            assertSame(car, plan.getPlanElements().get(1)); assertSame(carRoute, car.getRoute());
            var routed = TripStructureUtils.getLegs(plan).stream().filter(leg -> leg.getMode().equals("bike")).toList();
            assertEquals(1, routed.size());
            assertTrue(routed.getFirst().getRoute() instanceof NetworkRoute);
            var route = (NetworkRoute) routed.getFirst().getRoute();
            assertEquals(List.of(Id.createLinkId("l1")), route.getLinkIds());
            if (precomputed) {
                var legs = TripStructureUtils.getTrips(plan).get(1).getLegsOnly();
                assertEquals(333, legs.stream().mapToDouble(leg -> leg.getTravelTime().seconds()).sum(), 0);
                assertEquals(999, legs.stream().mapToDouble(leg -> leg.getRoute().getDistance()).sum(), 0);
            }
            assertTrue(routed.getFirst().getTravelTime().seconds() > 0);
            assertNotNull(scenario.getVehicles().getVehicles().get(route.getVehicleId()));
            assertEquals(Id.createVehicleId("existing-car"),
                    org.matsim.vehicles.VehicleUtils.getVehicleId(person, "car"));
            assertSame(live, scenario.getConfig());
            assertEquals(Set.of("car"), live.routing().getNetworkModes());
            ExportBikeRouting.run(scenario, target, () -> { throw new AssertionError("Complete routes must be preserved"); });
            assertSame(route, routed.getFirst().getRoute());
        }
    }
}
