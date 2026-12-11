package org.eqasim.switzerland.ch_cmdp.routing;

import static org.junit.Assert.*;
import java.nio.file.Files;
import java.util.Set;
import org.eqasim.core.components.config.EqasimConfigGroup;
import org.eqasim.core.components.flow.FlowUtils;
import org.eqasim.core.components.traffic.CrossingPenalty;
import org.eqasim.core.components.transit.departure.*;
import org.eqasim.core.simulation.dsim.EqasimDsimModule;
import org.eqasim.switzerland.ch_cmdp.dsim.DsimIntegration;
import org.eqasim.switzerland.ch_cmdp.routing.bike.*;
import org.eqasim.switzerland.ch_cmdp.routing.precomputed.PrecomputedDataModule;
import org.eqasim.switzerland.ch_cmdp.routing.walk.*;
import org.eqasim.switzerland.ch_cmdp.runtime.SimulationRuntime;
import org.junit.*;
import org.junit.rules.TemporaryFolder;
import org.matsim.api.core.v01.*;
import org.matsim.api.core.v01.population.Leg;
import org.matsim.core.config.*;
import org.matsim.core.config.groups.*;
import org.matsim.core.controler.*;
import org.matsim.core.network.NetworkUtils;
import org.matsim.core.population.io.PopulationReader;
import org.matsim.core.population.routes.NetworkRoute;
import org.matsim.core.router.TripStructureUtils;
import org.matsim.core.scenario.ScenarioUtils;
import org.matsim.facilities.ActivityFacility;

/** Exercises actual engine runs and final writers rather than only router construction. */
public class TestActiveModeSimulation {
    @Rule public TemporaryFolder temporary = new TemporaryFolder();

    @Test public void fileBikesRunForTwoIterationsAndExportTheirBaselineRouteType() throws Exception {
        for (boolean dsim : new boolean[] {false, true}) for (boolean routed : new boolean[] {false, true}) run(dsim, routed);
    }

    private void run(boolean dsim, boolean routed) throws Exception {
        var folder = temporary.newFolder().toPath();
        Files.writeString(folder.resolve("bike.csv"), "person_id,trip_id,origin_facility_id,destination_facility_id,distance_m,travel_time_s\np,0,home,work,987,321.125\n");
        var config = ConfigUtils.createConfig(new EqasimConfigGroup(), new BikeConfigGroup(), new WalkConfigGroup());
        config.setContext(folder.toUri().toURL());
        var cycling = ConfigUtils.addOrGetModule(config, BikeConfigGroup.class);
        cycling.setType(BikeConfigGroup.Type.precomputed); cycling.getPrecomputed().setFile("bike.csv"); cycling.getPrecomputed().setRouted(routed);
        config.controller().setOutputDirectory(folder.resolve("output").toString());
        config.controller().setCompressionType(ControllerConfigGroup.CompressionType.gzip);
        config.routing().setAccessEgressType(RoutingConfigGroup.AccessEgressType.none);
        config.controller().setLastIteration(1); config.controller().setCreateGraphs(false);
        config.controller().setWriteEventsInterval(0); config.controller().setWritePlansInterval(0);
        config.qsim().setNumberOfThreads(1); config.dsim().setThreads(1); config.qsim().setEndTime(2000);
        config.scoring().setWriteExperiencedPlans(false);
        for (String type : Set.of("home", "work")) config.scoring().addActivityParams(new ScoringConfigGroup.ActivityParams(type).setScoringThisActivityAtAll(false));
        config.replanning().addStrategySettings(new ReplanningConfigGroup.StrategySettings().setStrategyName("KeepLastSelected").setWeight(1));
        var integration = dsim ? DsimIntegration.load(true) : null; // File bikes must override even this old network request.
        var runtime = new SimulationRuntime(config, integration, false);
        assertEquals(!dsim && routed, config.routing().getNetworkModes().contains("bike"));
        var scenario = ScenarioUtils.createScenario(config);
        var a = NetworkUtils.createAndAddNode(scenario.getNetwork(), Id.createNodeId("a"), new Coord(0, 0));
        var b = NetworkUtils.createAndAddNode(scenario.getNetwork(), Id.createNodeId("b"), new Coord(100, 0));
        var road = NetworkUtils.createAndAddLink(scenario.getNetwork(), Id.createLinkId("road"), a, b, 100, 10, 1800, 1);
        var back = NetworkUtils.createAndAddLink(scenario.getNetwork(), Id.createLinkId("back"), b, a, 100, 10, 1800, 1);
        road.setAllowedModes(Set.of("car", "bike")); back.setAllowedModes(Set.of("car", "bike"));
        var factory = scenario.getPopulation().getFactory();
        var person = factory.createPerson(Id.createPersonId("p")); var plan = factory.createPlan();
        var home = factory.createActivityFromCoord("home", new Coord(20, 0)); home.setLinkId(road.getId()); home.setEndTime(100);
        var work = factory.createActivityFromCoord("work", new Coord(80, 0)); work.setLinkId(back.getId());
        home.setFacilityId(Id.create("home", ActivityFacility.class)); work.setFacilityId(Id.create("work", ActivityFacility.class));
        for (var activity : java.util.List.of(home, work)) {
            var facilities = scenario.getActivityFacilities();
            var facility = facilities.getFactory().createActivityFacility(activity.getFacilityId(), activity.getCoord(), activity.getLinkId());
            facility.addActivityOption(facilities.getFactory().createActivityOption(activity.getType()));
            facilities.addActivityFacility(facility);
        }
        var bike = factory.createLeg("bike"); TripStructureUtils.setRoutingMode(bike, "bike");
        plan.addActivity(home); plan.addLeg(bike); plan.addActivity(work); person.addPlan(plan);
        person.getAttributes().putAttribute("sourceMetadata", "restored"); scenario.getPopulation().addPerson(person);
        runtime.preprocess(scenario, true);
        var controller = new Controler(scenario);
        controller.addOverridingModule(new PrecomputedDataModule()); controller.addOverridingModule(new WalkModule());
        controller.addOverridingModule(new BikeModule()); controller.addOverridingModule(new MissingTripRoutingModule());
        controller.addOverridingModule(new AbstractModule() {
            @Override public void install() {
                bind(FlowUtils.class).toInstance(new FlowUtils(scenario));
                bind(CrossingPenalty.class).toInstance((link, now, vehicle) -> 0.0);
                bind(DepartureFinder.class).to(DefaultDepartureFinder.class);
                bind(org.matsim.pt.transitSchedule.api.TransitSchedule.class).toInstance(scenario.getTransitSchedule());
                addTravelTimeBinding("bike").toInstance((link, time, p, vehicle) -> link.getLength() / 4);
                addTravelDisutilityFactoryBinding("bike").toInstance(new org.matsim.core.router.costcalculators.OnlyTimeDependentTravelDisutilityFactory());
            }
        });
        if (dsim) {
            controller.addOverridingModule(new EqasimDsimModule());
            controller.addOverridingQSimModule(EqasimDsimModule.engineModule());
        }
        runtime.install(controller); controller.run();
        assertEquals(321.125, TripStructureUtils.getLegs(person.getSelectedPlan()).stream()
                .mapToDouble(leg -> leg.getTravelTime().seconds()).sum(), 0);
        var saved = ScenarioUtils.createScenario(ConfigUtils.createConfig());
        new PopulationReader(saved).readFile(folder.resolve("output/output_plans.xml.gz").toString());
        var legs = TripStructureUtils.getLegs(saved.getPopulation().getPersons().get(person.getId()).getSelectedPlan());
        assertEquals(routed, legs.stream().anyMatch(leg -> leg.getRoute() instanceof NetworkRoute));
        assertEquals(987, legs.stream().mapToDouble(leg -> leg.getRoute().getDistance()).sum(), 0);
        // MATSim's normal plans XML writer formats leg times at whole-second resolution.
        assertEquals(321, legs.stream().mapToDouble(leg -> leg.getTravelTime().seconds()).sum(), 0);
        assertEquals("restored", saved.getPopulation().getPersons().get(person.getId()).getAttributes().getAttribute("sourceMetadata"));
        var exported = ConfigUtils.loadConfig(folder.resolve("output/output_config.xml").toString(), new BikeConfigGroup());
        assertEquals(routed, exported.routing().getNetworkModes().contains("bike"));
        assertEquals("qsim", exported.controller().getMobsim());
        assertEquals(routed, ConfigUtils.addOrGetModule(exported, BikeConfigGroup.class).getPrecomputed().isRouted());
        var savedFile = ConfigUtils.addOrGetModule(exported, BikeConfigGroup.class).getPrecomputed().getFile();
        assertEquals(folder.resolve("bike.csv").toAbsolutePath().normalize(), java.nio.file.Path.of(
                ConfigGroup.getInputFileURL(exported.getContext(), savedFile).toURI()).normalize());
    }
}
