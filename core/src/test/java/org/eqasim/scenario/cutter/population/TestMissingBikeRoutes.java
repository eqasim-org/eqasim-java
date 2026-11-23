package org.eqasim.scenario.cutter.population;

import static org.junit.Assert.*;

import java.util.List;
import java.util.Set;

import org.eqasim.core.components.config.EqasimConfigGroup;
import org.eqasim.core.scenario.cutter.population.MissingBikeRoutes;
import org.eqasim.core.misc.InjectorBuilder;
import org.eqasim.scenario.cutter.TestRunScenarioCutterRoutes.MinimalConfigurator;
import org.junit.Test;
import org.matsim.api.core.v01.Coord;
import org.matsim.api.core.v01.Id;
import org.matsim.api.core.v01.Scenario;
import org.matsim.api.core.v01.population.Activity;
import org.matsim.api.core.v01.population.Leg;
import org.matsim.core.config.CommandLine;
import org.matsim.core.config.ConfigUtils;
import org.matsim.core.controler.AbstractModule;
import org.matsim.core.gbl.MatsimRandom;
import org.matsim.core.population.PopulationUtils;
import org.matsim.core.population.routes.LinkNetworkRouteFactory;
import org.matsim.core.population.routes.NetworkRoute;
import org.matsim.core.population.routes.RouteUtils;
import org.matsim.core.router.TripStructureUtils;
import org.matsim.core.scenario.ScenarioUtils;
import org.matsim.core.utils.timing.TimeInterpretationModule;
import org.matsim.vehicles.VehicleUtils;

public class TestMissingBikeRoutes {
    private Scenario scenario() {
        var config = ConfigUtils.createConfig(new EqasimConfigGroup());
        config.transit().setUseTransit(false);
        config.routing().setNetworkModes(List.of("car", "bike"));
        config.routing().removeTeleportedModeParams("bike");
        config.qsim().setMainModes(List.of("car", "bike"));
        var scenario = ScenarioUtils.createScenario(config);
        var network = scenario.getNetwork(); var factory = network.getFactory();
        for (int i = 0; i < 4; i++) network.addNode(factory.createNode(Id.createNodeId(i), new Coord(i * 1000, 0, 0)));
        for (String id : List.of("start", "cycleway", "motorway", "end")) {
            int from = id.equals("start") ? 0 : id.equals("end") ? 2 : 1;
            var link = factory.createLink(Id.createLinkId(id), network.getNodes().get(Id.createNodeId(from)),
                    network.getNodes().get(Id.createNodeId(from + 1)));
            link.setLength(1000); link.setFreespeed(10); link.setAllowedModes(Set.of("car", "bike"));
            link.getAttributes().putAttribute("osm:way:highway", id.equals("motorway") ? "motorway" : "cycleway");
            network.addLink(link);
            var reverse = factory.createLink(Id.createLinkId("reverse-" + id), link.getToNode(), link.getFromNode());
            // Bike is connected, while car is deliberately not. Repair must not initialize a car router.
            reverse.setLength(1000); reverse.setFreespeed(10); reverse.setAllowedModes(Set.of("bike"));
            reverse.getAttributes().putAttribute("osm:way:highway", "cycleway"); network.addLink(reverse);
        }
        return scenario;
    }

    private Activity activity(String type, String link, double end) {
        var activity = PopulationUtils.createActivityFromCoordAndLinkId(type,
                new Coord(link.equals("start") ? 500 : 2500, 0), Id.createLinkId(link));
        activity.setEndTime(end); return activity;
    }

    private Leg leg(String mode) {
        var leg = PopulationUtils.createLeg(mode); leg.setRoutingMode(mode);
        leg.setDepartureTime(100); leg.setTravelTime(600); return leg;
    }

    @Test public void onlyMissingBikeTripsAreRoutedWithBikeDisutility() throws Exception {
        for (boolean teleported : List.of(false, true)) {
            MatsimRandom.reset(42);
            var scenario = scenario();
            var person = PopulationUtils.getFactory().createPerson(Id.createPersonId("person"));
            var plan = PopulationUtils.createPlan(person);
            var missing = leg("bike");
            if (teleported) missing.setRoute(RouteUtils.createGenericRouteImpl(Id.createLinkId("start"), Id.createLinkId("end")));
            var complete = leg("bike");
            var route = (NetworkRoute) new LinkNetworkRouteFactory().createRoute(Id.createLinkId("start"), Id.createLinkId("end"));
            route.setLinkIds(Id.createLinkId("start"), List.of(Id.createLinkId("motorway")), Id.createLinkId("end"));
            complete.setRoute(route);
            var car = leg("car"); // Other missing modes must stay untouched for the normal validator.
            plan.addActivity(activity("home", "start", 100)); plan.addLeg(missing);
            plan.addActivity(activity("work", "end", 3600)); plan.addLeg(car);
            plan.addActivity(activity("home", "start", 5000)); plan.addLeg(complete);
            plan.addActivity(activity("work", "end", 6000)); person.addPlan(plan);
            scenario.getPopulation().addPerson(person);
            var type = VehicleUtils.createVehicleType(Id.createVehicleTypeId("bike")); type.setNetworkMode("bike");
            scenario.getVehicles().addVehicleType(type);
            scenario.getVehicles().addVehicle(VehicleUtils.createVehicle(Id.createVehicleId("bike"), type));
            VehicleUtils.insertVehicleIdsIntoAttributes(person, java.util.Map.of("bike", Id.createVehicleId("bike")));
            assertTrue(MissingBikeRoutes.hasMissingRoutes(scenario));
            var configurator = new MinimalConfigurator(new CommandLine.Builder(new String[0]).build());
            var injector = new InjectorBuilder(scenario, configurator)
                    .addOverridingModule(new TimeInterpretationModule())
                    .addOverridingModule(new AbstractModule() {
                        @Override public void install() { bind(MissingBikeRoutes.Worker.class); }
                    }).build();
            MissingBikeRoutes.run(scenario, 1, injector.getProvider(MissingBikeRoutes.Worker.class));
            assertFalse(MissingBikeRoutes.hasMissingRoutes(scenario));
            var trips = TripStructureUtils.getTrips(plan);
            var repaired = trips.getFirst().getLegsOnly().stream().filter(l -> l.getMode().equals("bike")).findFirst().orElseThrow();
            assertTrue(repaired.getRoute() instanceof NetworkRoute);
            assertEquals(List.of(Id.createLinkId("cycleway")), ((NetworkRoute) repaired.getRoute()).getLinkIds());
            assertTrue(repaired.getDepartureTime().isDefined()); assertTrue(repaired.getTravelTime().isDefined());
            assertSame(car, trips.get(1).getLegsOnly().getFirst()); assertNull(car.getRoute());
            assertSame(complete, trips.get(2).getLegsOnly().getFirst()); assertSame(route, complete.getRoute());
            // A second pass must not even construct a worker.
            MissingBikeRoutes.run(scenario, 1, () -> { throw new AssertionError("Already routed"); });
        }
    }

    @Test public void teleportedBikesAndOtherModesDoNotTriggerRouting() {
        var scenario = scenario();
        var person = PopulationUtils.getFactory().createPerson(Id.createPersonId("person"));
        var plan = PopulationUtils.createPlan(person);
        plan.addActivity(activity("home", "start", 100)); plan.addLeg(leg("bike"));
        plan.addActivity(activity("work", "end", 3600)); person.addPlan(plan); scenario.getPopulation().addPerson(person);
        scenario.getConfig().qsim().setMainModes(List.of("car"));
        assertFalse(MissingBikeRoutes.hasMissingRoutes(scenario));
        MissingBikeRoutes.run(scenario, 1, () -> { throw new AssertionError("Bike is not simulated"); });
        scenario.getConfig().qsim().setMainModes(List.of("car", "bike"));
        ((Leg) plan.getPlanElements().get(1)).setMode("car");
        ((Leg) plan.getPlanElements().get(1)).setRoutingMode("car");
        assertFalse(MissingBikeRoutes.hasMissingRoutes(scenario));
    }
}
