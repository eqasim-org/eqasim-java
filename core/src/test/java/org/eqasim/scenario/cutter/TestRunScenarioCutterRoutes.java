package org.eqasim.scenario.cutter;

import static org.junit.Assert.*;

import java.nio.file.Path;
import java.util.List;
import java.util.Set;

import org.eqasim.core.components.transit.departure.DepartureFinder;
import org.eqasim.core.components.config.EqasimConfigGroup;
import org.eqasim.core.components.traffic.EqasimTrafficModule;
import org.eqasim.core.scenario.cutter.RunScenarioCutter;
import org.eqasim.core.scenario.cutter.ScenarioWriter;
import org.eqasim.core.simulation.EqasimConfigurator;
import org.geotools.feature.DefaultFeatureCollection;
import org.geotools.feature.simple.SimpleFeatureBuilder;
import org.geotools.feature.simple.SimpleFeatureTypeBuilder;
import org.geotools.geopkg.FeatureEntry;
import org.geotools.geopkg.GeoPackage;
import org.geotools.referencing.CRS;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.locationtech.jts.geom.Coordinate;
import org.locationtech.jts.geom.GeometryFactory;
import org.locationtech.jts.geom.Polygon;
import org.matsim.api.core.v01.Coord;
import org.matsim.api.core.v01.Id;
import org.matsim.api.core.v01.Scenario;
import org.matsim.api.core.v01.population.Leg;
import org.matsim.api.core.v01.population.Activity;
import org.matsim.core.config.CommandLine;
import org.matsim.core.config.Config;
import org.matsim.core.config.ConfigUtils;
import org.matsim.core.controler.AbstractModule;
import org.matsim.core.controler.Controler;
import org.matsim.core.population.PopulationUtils;
import org.matsim.core.population.routes.LinkNetworkRouteFactory;
import org.matsim.core.population.routes.NetworkRoute;
import org.matsim.core.population.routes.RouteUtils;
import org.matsim.core.scenario.ScenarioUtils;
import org.matsim.vehicles.VehicleUtils;

public class TestRunScenarioCutterRoutes {
    @Rule public TemporaryFolder temporary = new TemporaryFolder();

    /** Exercise MATSim injection and the actual CLI without unrelated mode-choice datasets. */
    public static class MinimalConfigurator extends EqasimConfigurator {
        public MinimalConfigurator(CommandLine commandLine) { super(commandLine); }
        @Override public void updateConfig(Config config) {
            if (config.routing().getNetworkModes().contains("bike")) ConfigUtils.addOrGetModule(config, EqasimConfigGroup.class);
        }
        @Override public void configureScenario(Scenario scenario) { }
        @Override public void configureController(Controler controller) {
            if (controller.getConfig().routing().getNetworkModes().contains("bike")) {
                controller.addOverridingModule(new EqasimTrafficModule());
            }
            controller.addOverridingModule(new AbstractModule() {
                @Override public void install() {
                    bind(DepartureFinder.class).toInstance((r, a, e, t) -> {
                        throw new AssertionError("No PT departure is needed in this road-only fixture");
                    });
                }
                @com.google.inject.Provides
                org.matsim.pt.transitSchedule.api.TransitSchedule provideSchedule(Scenario scenario) {
                    return scenario.getTransitSchedule();
                }
            });
        }
    }

    @Test public void skipRoutingWritesValidRoutesAndRepeatedCutPreservesThem() throws Exception {
        cutAndReload("car");
    }

    @Test public void missingBikeRouteIsPreparedBeforeValidationEvenWhenFinalRoutingIsSkipped() throws Exception {
        cutAndReload("bike");
    }

    @Test public void terminalConnectorsSurviveCutReloadAndFinalRouting() throws Exception {
        cutAndReload("car", true);
    }

    @Test public void finalRoutingUsesLegalOutsideApproachToRestrictedDestination() throws Exception {
        cutAndReload("car", false, true);
    }

    private void cutAndReload(String mode) throws Exception {
        cutAndReload(mode, false);
    }

    private void cutAndReload(String mode, boolean terminals) throws Exception {
        cutAndReload(mode, terminals, false);
    }

    private void cutAndReload(String mode, boolean terminals, boolean restrictedDestination) throws Exception {
        Path input = temporary.newFolder("input").toPath();
        Path shape = input.resolve("extent.gpkg");
        writeShape(shape);
        var config = ConfigUtils.createConfig();
        config.transit().setUseTransit(false);
        config.routing().getOrCreateModeRoutingParams("outside").setTeleportedModeSpeed(1000.0);
        config.routing().getOrCreateModeRoutingParams("walk").setTeleportedModeSpeed(1.0);
        config.qsim().setVehiclesSource(org.matsim.core.config.groups.QSimConfigGroup.VehiclesSource.fromVehiclesData);
        if (mode.equals("bike")) {
            config.routing().setNetworkModes(List.of("car", "bike"));
            config.routing().removeTeleportedModeParams("bike");
            config.qsim().setMainModes(List.of("car", "bike"));
        }
        config.network().setInputFile("network.xml.gz"); config.plans().setInputFile("population.xml.gz");
        config.facilities().setInputFile("facilities.xml.gz"); config.vehicles().setVehiclesFile("vehicles.xml.gz");
        config.transit().setVehiclesFile("transit_vehicles.xml.gz");
        for (String type : List.of("home", "work", "outside")) {
            var params = new org.matsim.core.config.groups.ScoringConfigGroup.ActivityParams(type);
            params.setScoringThisActivityAtAll(false); config.scoring().addActivityParams(params);
        }
        var scenario = ScenarioUtils.createScenario(config);
        // MATSim's vehicles schema requires a type even for an empty road-only transit fleet.
        var busType = VehicleUtils.createVehicleType(Id.create("bus", org.matsim.vehicles.VehicleType.class));
        busType.setNetworkMode("bus"); scenario.getTransitVehicles().addVehicleType(busType);
        var network = scenario.getNetwork(); var factory = network.getFactory();
        double[] xs = {100, 200, 19800, 19900};
        for (int i = 0; i < xs.length; i++) network.addNode(factory.createNode(Id.createNodeId(i), new Coord(xs[i], 0)));
        for (int i = 0; i < xs.length - 1; i++) {
            for (boolean reverse : List.of(false, true)) {
                var link = factory.createLink(Id.createLinkId(reverse ? "reverse" + i : Integer.toString(i)),
                        network.getNodes().get(Id.createNodeId(reverse ? i + 1 : i)),
                        network.getNodes().get(Id.createNodeId(reverse ? i : i + 1)));
                link.setLength(xs[i + 1] - xs[i]); link.setFreespeed(10); link.setCapacity(1000);
                link.setNumberOfLanes(1); link.setAllowedModes(Set.of("car", "bike")); network.addLink(link);
            }
        }
        if (restrictedDestination) {
            network.addNode(factory.createNode(Id.createNodeId("detour"), new Coord(19800, 3000)));
            var detourIn = factory.createLink(Id.createLinkId("detour_in"), network.getNodes().get(Id.createNodeId(1)),
                    network.getNodes().get(Id.createNodeId("detour")));
            var detourOut = factory.createLink(Id.createLinkId("detour_out"), network.getNodes().get(Id.createNodeId("detour")),
                    network.getNodes().get(Id.createNodeId(2)));
            for (var link : List.of(detourIn, detourOut)) {
                link.setAllowedModes(Set.of("car", "bike")); link.setLength(11000); link.setFreespeed(10);
                link.setCapacity(2000); link.setNumberOfLanes(1); network.addLink(link);
            }
            org.matsim.core.network.NetworkUtils.getOrCreateDisallowedNextLinks(network.getLinks().get(Id.createLinkId(1)))
                    .addDisallowedLinkSequence("car", List.of(Id.createLinkId(2)));
        }
        if (terminals) {
            // Input cleaning belongs to the cutter: an unused outside branch has no legal car return.
            network.addNode(factory.createNode(Id.createNodeId("unused_dead_end"), new Coord(45000, 1000)));
            var towardsDeadEnd = factory.createLink(Id.createLinkId("unused_to_dead_end"),
                    network.getNodes().get(Id.createNodeId(3)), network.getNodes().get(Id.createNodeId("unused_dead_end")));
            var fromDeadEnd = factory.createLink(Id.createLinkId("unused_from_dead_end"),
                    network.getNodes().get(Id.createNodeId("unused_dead_end")), network.getNodes().get(Id.createNodeId(3)));
            for (var link : List.of(towardsDeadEnd, fromDeadEnd)) {
                link.setAllowedModes(Set.of("car")); link.setLength(25000); link.setFreespeed(10);
                link.setCapacity(2000); link.setNumberOfLanes(1); network.addLink(link);
            }
            org.matsim.core.network.NetworkUtils.getOrCreateDisallowedNextLinks(towardsDeadEnd)
                    .addDisallowedLinkSequence("car", List.of(fromDeadEnd.getId()));
            network.addNode(factory.createNode(Id.createNodeId("entry"), new Coord(-500, 0)));
            network.addNode(factory.createNode(Id.createNodeId("exit"), new Coord(20500, 0)));
            var entrance = factory.createLink(Id.createLinkId("borderEndpoint:in:123:part"),
                    network.getNodes().get(Id.createNodeId("entry")), network.getNodes().get(Id.createNodeId(0)));
            var exit = factory.createLink(Id.createLinkId("borderEndpoint:out:456:part"),
                    network.getNodes().get(Id.createNodeId(3)), network.getNodes().get(Id.createNodeId("exit")));
            for (var link : List.of(entrance, exit)) {
                link.setAllowedModes(Set.of("car")); link.setLength(600); link.setFreespeed(10);
                link.setCapacity(2000); link.setNumberOfLanes(1); link.getAttributes().putAttribute("borderEndpoint", "true");
                network.addLink(link);
            }
        }
        var person = scenario.getPopulation().getFactory().createPerson(Id.createPersonId("person"));
        var plan = PopulationUtils.createPlan(person);
        for (boolean origin : List.of(true, false)) {
            var facility = scenario.getActivityFacilities().getFactory().createActivityFacility(
                    Id.create(origin ? "origin" : "destination", org.matsim.facilities.ActivityFacility.class),
                    new Coord(origin ? -100 : 20100, 0), terminals ? Id.createLinkId(origin
                            ? "borderEndpoint:in:123:part" : "borderEndpoint:out:456:part") : Id.createLinkId(origin ? 0 : 2));
            facility.addActivityOption(scenario.getActivityFacilities().getFactory().createActivityOption("outside"));
            scenario.getActivityFacilities().addActivityFacility(facility);
            var activity = PopulationUtils.createActivityFromCoordAndLinkId("outside", facility.getCoord(), facility.getLinkId());
            activity.setFacilityId(facility.getId());
            if (origin) {
                activity.setEndTime(100); plan.addActivity(activity);
                var access = walk(100, 200, 0, 0, mode);
                access.getRoute().setStartLinkId(facility.getLinkId());
                plan.addLeg(access);
                plan.addActivity(interaction(100, 0, 300));
                var car = PopulationUtils.createLeg(mode); car.setRoutingMode(mode);
                car.setDepartureTime(300); car.setTravelTime(2000);
                var route = (NetworkRoute) new LinkNetworkRouteFactory().createRoute(Id.createLinkId(0), Id.createLinkId(2));
                route.setLinkIds(Id.createLinkId(0), List.of(Id.createLinkId(1)), Id.createLinkId(2));
                route.setVehicleId(Id.createVehicleId("vehicle")); route.setDistance(19800); route.setTravelTime(2000);
                if (!mode.equals("bike")) car.setRoute(route);
                plan.addLeg(car);
                plan.addActivity(interaction(19900, 2, 2300));
                plan.addLeg(walk(2300, 200, 2, 2, mode));
            } else {
                ((Leg) plan.getPlanElements().getLast()).getRoute().setEndLinkId(facility.getLinkId());
                plan.addActivity(activity);
            }
        }
        person.addPlan(plan); scenario.getPopulation().addPerson(person);
        var selected = PopulationUtils.createPlan(person); PopulationUtils.copyFromTo(plan, selected);
        selected.getAttributes().putAttribute("selected-plan-marker", "preserved");
        person.addPlan(selected); person.setSelectedPlan(selected);
        var type = VehicleUtils.createVehicleType(Id.create("car", org.matsim.vehicles.VehicleType.class));
        type.setNetworkMode(mode); scenario.getVehicles().addVehicleType(type);
        scenario.getVehicles().addVehicle(VehicleUtils.createVehicle(Id.createVehicleId("vehicle"), type));
        VehicleUtils.insertVehicleIdsIntoAttributes(person, java.util.Map.of(mode, Id.createVehicleId("vehicle")));
        new ScenarioWriter(config, scenario, "").run(input.toFile());
        Double bikeDeparture = null;
        for (String outputName : List.of("first", "second", "rerouted")) {
            Path output = temporary.getRoot().toPath().resolve(outputName);
            RunScenarioCutter.main(new String[] {"--config-path", input.resolve("config.xml").toString(),
                    "--extent-path", shape.toString(), "--output-path", output.toString(), "--threads", "1",
                    "--skip-routing", Boolean.toString(!restrictedDestination && !outputName.equals("rerouted")),
                    "--eqasim-configurator", MinimalConfigurator.class.getName()});
            var reloaded = ScenarioUtils.loadScenario(ConfigUtils.loadConfig(output.resolve("config.xml").toString()));
            if (terminals) {
                assertNull(reloaded.getNetwork().getLinks().get(Id.createLinkId("unused_to_dead_end")));
                for (String id : List.of("borderEndpoint:in:123:part", "borderEndpoint:out:456:part")) {
                    var reverse = reloaded.getNetwork().getLinks().get(Id.createLinkId("duplicate:" + id));
                    assertNotNull(reverse); assertEquals(Set.of("car"), reverse.getAllowedModes());
                    assertEquals(1, reverse.getFreespeed(), 0); assertEquals(1, reverse.getCapacity(), 0);
                }
                assertEquals(2, reloaded.getNetwork().getLinks().keySet().stream()
                        .filter(id -> id.toString().startsWith("duplicate:borderEndpoint:")).count());
            }
            var elements = reloaded.getPopulation().getPersons().get(person.getId()).getSelectedPlan().getPlanElements();
            assertEquals("preserved", reloaded.getPopulation().getPersons().get(person.getId()).getSelectedPlan()
                    .getAttributes().getAttribute("selected-plan-marker"));
            if (outputName.equals("rerouted") || restrictedDestination) {
                assertTrue(elements.stream().anyMatch(e -> e instanceof Leg leg && leg.getMode().equals(mode)
                        && leg.getRoute() instanceof NetworkRoute));
                if (restrictedDestination) {
                    // A repeated cut splits the outside excursion into separate car segments.
                    var used = new java.util.HashSet<Id<org.matsim.api.core.v01.network.Link>>();
                    for (var element : elements) if (element instanceof Leg leg && leg.getMode().equals("car")) {
                        var route = (NetworkRoute) leg.getRoute();
                        used.add(route.getStartLinkId()); used.addAll(route.getLinkIds()); used.add(route.getEndLinkId());
                    }
                    assertTrue(outputName + ": " + used, used.containsAll(List.of(Id.createLinkId("detour_in"), Id.createLinkId("detour_out"))));
                    input = output;
                }
                if (terminals) {
                    for (String id : List.of("borderEndpoint:in:123:part", "borderEndpoint:out:456:part")) {
                        var link = reloaded.getNetwork().getLinks().get(Id.createLinkId(id)); assertNotNull(link);
                        assertEquals(Set.of("car"), link.getAllowedModes());
                        assertEquals("true", link.getAttributes().getAttribute("borderEndpoint"));
                    }
                }
                continue;
            }
            if (mode.equals("bike")) {
                var bike = elements.stream().filter(e -> e instanceof Leg leg && leg.getMode().equals("bike"))
                        .map(e -> (Leg) e).findFirst().orElseThrow();
                assertTrue(bike.getRoute() instanceof NetworkRoute);
                assertEquals(List.of(Id.createLinkId(1)), ((NetworkRoute) bike.getRoute()).getLinkIds());
                assertEquals(Id.createVehicleId("vehicle"), ((NetworkRoute) bike.getRoute()).getVehicleId());
                assertTrue(bike.getDepartureTime().seconds() >= 100);
                if (bikeDeparture == null) bikeDeparture = bike.getDepartureTime().seconds();
                else assertEquals(bikeDeparture, bike.getDepartureTime().seconds(), 0);
                input = output;
                continue;
            }
            assertEquals(7, elements.size());
            assertEquals(0, ((Activity) elements.getFirst()).getCoord().getX(), 0);
            assertEquals(20000, ((Activity) elements.getLast()).getCoord().getX(), 0);
            var retainedCar = (Leg) elements.get(3);
            assertEquals("car", retainedCar.getMode()); assertEquals(300, retainedCar.getDepartureTime().seconds(), 0);
            assertEquals(List.of(Id.createLinkId(1)), ((NetworkRoute) retainedCar.getRoute()).getLinkIds());
            assertEquals(Id.createVehicleId("vehicle"), ((NetworkRoute) retainedCar.getRoute()).getVehicleId());
            assertEquals(100, ((Leg) elements.get(1)).getTravelTime().seconds(), 0);
            assertEquals(100, ((Leg) elements.get(5)).getTravelTime().seconds(), 0);
            input = output;
        }
    }

    private Activity interaction(double x, int link, double end) {
        var a = PopulationUtils.createActivityFromCoordAndLinkId("car interaction", new Coord(x, 0), Id.createLinkId(link));
        a.setEndTime(end); a.setMaximumDuration(0); return a;
    }

    private Leg walk(double departure, double duration, int start, int end, String mode) {
        var leg = PopulationUtils.createLeg("walk"); leg.setRoutingMode(mode);
        leg.setDepartureTime(departure); leg.setTravelTime(duration);
        var route = RouteUtils.createGenericRouteImpl(Id.createLinkId(start), Id.createLinkId(end));
        route.setDistance(200); route.setTravelTime(duration); leg.setRoute(route); return leg;
    }

    private void writeShape(Path path) throws Exception {
        var type = new SimpleFeatureTypeBuilder(); type.setName("extent"); type.setCRS(CRS.decode("EPSG:2056"));
        type.add("geometry", Polygon.class);
        var builder = new SimpleFeatureBuilder(type.buildFeatureType());
        builder.add(new GeometryFactory().createPolygon(new Coordinate[] {new Coordinate(0, -1000),
                new Coordinate(20000, -1000), new Coordinate(20000, 1000), new Coordinate(0, 1000), new Coordinate(0, -1000)}));
        var features = new DefaultFeatureCollection(); features.add(builder.buildFeature("extent"));
        try (var gpkg = new GeoPackage(path.toFile())) {
            gpkg.init(); var entry = new FeatureEntry(); entry.setTableName("extent"); entry.setSrid(2056);
            gpkg.add(entry, features);
        }
    }
}
