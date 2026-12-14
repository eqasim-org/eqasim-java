package org.eqasim.switzerland.ch_cmdp.routing.adaptive_schedule;

import static org.junit.Assert.*;
import java.util.*;
import java.nio.file.*;
import java.util.concurrent.*;
import ch.sbb.matsim.config.*;
import ch.sbb.matsim.routing.pt.raptor.*;
import org.eqasim.core.components.raptor.*;
import org.eqasim.switzerland.ch_cmdp.routing.rustRouting.*;
import org.junit.*;
import org.junit.rules.TemporaryFolder;
import org.matsim.api.core.v01.*;
import org.matsim.api.core.v01.events.*;
import org.matsim.api.core.v01.population.*;
import org.matsim.core.api.experimental.events.*;
import org.matsim.core.config.*;
import org.matsim.core.controler.Controler;
import org.matsim.core.controler.events.*;
import org.matsim.core.population.PopulationUtils;
import org.matsim.core.population.routes.RouteUtils;
import org.matsim.core.router.*;
import org.matsim.core.scenario.ScenarioUtils;
import org.matsim.facilities.*;
import org.matsim.pt.transitSchedule.api.*;
import org.matsim.pt.routes.TransitPassengerRoute;

/** Deterministic bus-to-train fixture; the bus becomes too late for the first train. */
public class TestAdaptiveSchedule {
    @Rule public TemporaryFolder temp = new TemporaryFolder();
    private Scenario scenario() throws Exception {
        var cfg = ConfigUtils.createConfig(new AdaptiveScheduleConfigGroup(), new SwissRailRaptorConfigGroup(),
                new EqasimRaptorConfigGroup(), new RustRoutingConfigGroup(), new SBBTransitConfigGroup());
        cfg.transit().setUseTransit(true); cfg.controller().setMobsim("qsim");
        cfg.controller().setOutputDirectory(temp.newFolder().toString());
        cfg.controller().setLastIteration(9);
        cfg.transitRouter().setSearchRadius(100); cfg.transitRouter().setExtensionRadius(100);
        cfg.transitRouter().setMaxBeelineWalkConnectionDistance(100);
        cfg.transitRouter().setAdditionalTransferTime(5);
        var settings = ConfigUtils.addOrGetModule(cfg, AdaptiveScheduleConfigGroup.class);
        settings.setEnabled(true); settings.setLearningRate(1); settings.setMinimumObservations(1);
        ConfigUtils.addOrGetModule(cfg, SBBTransitConfigGroup.class).setDeterministicServiceModes(Set.of("rail"));
        var rust = ConfigUtils.addOrGetModule(cfg, RustRoutingConfigGroup.class);
        rust.libraryPath = System.getProperty("rust.router.test.library", ""); rust.enabled = true;
        var scenario = ScenarioUtils.createScenario(cfg); var net = scenario.getNetwork(); var nf = net.getFactory();
        for (int i = 0; i < 4; i++) net.addNode(nf.createNode(Id.createNodeId(i), new Coord(i * 10000, 0)));
        for (int i = 0; i < 3; i++) {
            var link = nf.createLink(Id.createLinkId("l" + i), net.getNodes().get(Id.createNodeId(i)), net.getNodes().get(Id.createNodeId(i + 1)));
            link.setLength(10000); link.setFreespeed(10); link.setCapacity(1000); link.setNumberOfLanes(1); net.addLink(link);
            var back = nf.createLink(Id.createLinkId("back" + i), link.getToNode(), link.getFromNode());
            back.setLength(10000); back.setFreespeed(10); back.setCapacity(1000); back.setNumberOfLanes(1); net.addLink(back);
        }
        var schedule = scenario.getTransitSchedule(); var f = schedule.getFactory();
        for (int i = 0; i < 3; i++) { var stop = f.createTransitStopFacility(Id.create("s" + i, TransitStopFacility.class), new Coord(i * 10000, 0), false);
            stop.setLinkId(Id.createLinkId("l" + i)); schedule.addStopFacility(stop); }
        addRoute(scenario, "bus", 0, 1, 100); addRoute(scenario, "rail", 1, 2, 800, 2000);
        schedule.getMinimalTransferTimes().set(Id.create("s1", TransitStopFacility.class), Id.create("s1", TransitStopFacility.class), 5);
        return scenario;
    }
    private void addRoute(Scenario scenario, String mode, int from, int to, double... times) {
        var schedule = scenario.getTransitSchedule(); var f = schedule.getFactory();
        var first = schedule.getFacilities().get(Id.create("s" + from, TransitStopFacility.class));
        var last = schedule.getFacilities().get(Id.create("s" + to, TransitStopFacility.class));
        var route = f.createTransitRoute(Id.create(mode, TransitRoute.class), RouteUtils.createLinkNetworkRouteImpl(first.getLinkId(), last.getLinkId()),
                List.of(f.createTransitRouteStop(first, 0, 0), f.createTransitRouteStop(last, 600, 600)), mode);
        for (double time : times) route.addDeparture(f.createDeparture(Id.create("d" + (int)time, Departure.class), time));
        var line = f.createTransitLine(Id.create(mode, TransitLine.class)); line.addRoute(route); schedule.addTransitLine(line);
    }
    private static TransitRoute bus(TransitSchedule schedule) { return schedule.getTransitLines().get(Id.create("bus", TransitLine.class)).getRoutes().get(Id.create("bus", TransitRoute.class)); }
    private static final AdaptiveScheduleState.RouteKey BUS = new AdaptiveScheduleState.RouteKey("bus", "bus");
    private void delay(AdaptiveScheduleListener listener, double seconds) {
        var vehicle = Id.createVehicleId("v");
        listener.handleEvent(new TransitDriverStartsEvent(100, Id.createPersonId("driver"), vehicle, Id.create("bus", TransitLine.class), Id.create("bus", TransitRoute.class), Id.create("d100", Departure.class)));
        listener.handleEvent(new VehicleArrivesAtFacilityEvent(700 + seconds, vehicle, Id.create("s1", TransitStopFacility.class), seconds));
        listener.handleEvent(new VehicleDepartsAtFacilityEvent(700 + seconds, vehicle, Id.create("s1", TransitStopFacility.class), seconds));
    }
    private static RoutingRequest request() {
        var f = FacilitiesUtils.createActivityFacilities().getFactory();
        return DefaultRoutingRequest.of(f.createActivityFacility(Id.create("from", ActivityFacility.class), new Coord(0, 0), Id.createLinkId("l0")),
                f.createActivityFacility(Id.create("to", ActivityFacility.class), new Coord(20000, 0), Id.createLinkId("l2")), 0,
                PopulationUtils.getFactory().createPerson(Id.createPersonId("p")), null);
    }
    private static double arrival(List<? extends PlanElement> legs) {
        Leg last = (Leg) legs.getLast(); return last.getDepartureTime().seconds() + last.getTravelTime().seconds();
    }
    @Test public void commandLineCanEnableTheModuleOnAnExistingConfigWithoutItsSection() throws Exception {
        var command = new CommandLine.Builder(new String[]{"--config:adaptiveSchedule.enabled", "true"}).build();
        var cfg = ConfigUtils.createConfig();
        new org.eqasim.switzerland.ch_cmdp.SwitzerlandConfigurator(command).updateConfig(cfg);
        command.applyConfiguration(cfg);
        assertTrue(ConfigUtils.addOrGetModule(cfg, AdaptiveScheduleConfigGroup.class).isEnabled());
    }
    @Test public void eventDelaysLearnWithoutChangingOriginalAndDoNotAccumulate() throws Exception {
        var scenario = scenario(); var state = AdaptiveScheduleState.get(scenario); var listener = new AdaptiveScheduleListener(state);
        delay(listener, 300); assertTrue(state.update());
        assertEquals(600, bus(scenario.getTransitSchedule()).getStops().get(1).getArrivalOffset().seconds(), 0);
        assertEquals(900, bus(state.snapshot().schedule()).getStops().get(1).getArrivalOffset().seconds(), 0);
        delay(listener, 300); assertFalse(state.update()); assertEquals(1, state.snapshot().version());
        delay(listener, 0); assertTrue(state.update()); assertEquals(600, bus(state.snapshot().schedule()).getStops().get(1).getArrivalOffset().seconds(), 0);
        assertFalse(state.update());
    }
    @Test public void smoothingMinimumSamplesClampAndOffsetOrdering() throws Exception {
        var scenario = scenario(); var cfg = ConfigUtils.addOrGetModule(scenario.getConfig(), AdaptiveScheduleConfigGroup.class);
        cfg.setMinimumObservations(2); cfg.setLearningRate(.5); cfg.setMaximumDelaySeconds(400);
        var state = AdaptiveScheduleState.get(scenario);
        state.observe(BUS, 0, true, 1000); assertFalse(state.update());
        for (int i = 0; i < 2; i++) { state.observe(BUS, 0, true, 1000); state.observe(BUS, 1, false, -50); }
        assertTrue(state.update()); var stops = bus(state.snapshot().schedule()).getStops();
        assertEquals(200, stops.getFirst().getDepartureOffset().seconds(), 0);
        assertTrue(stops.getLast().getArrivalOffset().seconds() >= stops.getFirst().getDepartureOffset().seconds());
        assertTrue(stops.getLast().getDepartureOffset().seconds() >= stops.getLast().getArrivalOffset().seconds());
        assertNotNull(state.snapshot().schedule().getMinimalTransferTimes());
    }
    @Test public void repeatedStopFacilitiesAreMatchedByOccurrence() throws Exception {
        var scenario = scenario(); var schedule = scenario.getTransitSchedule(); var f = schedule.getFactory();
        var line = schedule.getTransitLines().get(Id.create("bus", TransitLine.class)); var old = bus(schedule);
        var first = old.getStops().getFirst().getStopFacility(); var second = old.getStops().getLast().getStopFacility();
        var loop = f.createTransitRoute(old.getId(), old.getRoute(), List.of(f.createTransitRouteStop(first, 0, 0),
                f.createTransitRouteStop(second, 600, 600), f.createTransitRouteStop(first, 1200, 1200)), "bus");
        old.getDepartures().values().forEach(loop::addDeparture); line.removeRoute(old); line.addRoute(loop);
        var state = AdaptiveScheduleState.get(scenario); var listener = new AdaptiveScheduleListener(state); var vehicle = Id.createVehicleId("v");
        listener.handleEvent(new TransitDriverStartsEvent(100, Id.createPersonId("driver"), vehicle, line.getId(), loop.getId(), Id.create("d100", Departure.class)));
        for (int i = 0; i < 3; i++) {
            var stop = loop.getStops().get(i).getStopFacility(); double time = 100 + i * 600 + (i == 2 ? 300 : 0);
            listener.handleEvent(new VehicleArrivesAtFacilityEvent(time, vehicle, stop.getId(), 0));
            listener.handleEvent(new VehicleDepartsAtFacilityEvent(time, vehicle, stop.getId(), 0));
        }
        state.update(); var stops = bus(state.snapshot().schedule()).getStops();
        assertEquals(0, stops.getFirst().getArrivalOffset().seconds(), 0);
        assertEquals(1500, stops.getLast().getArrivalOffset().seconds(), 0);
    }
    @Test public void terminalDeparturePlaceholderIsNormalizedOnlyInTheRoutingCopy() throws Exception {
        var scenario = scenario(); var schedule = scenario.getTransitSchedule(); var factory = schedule.getFactory();
        var original = bus(schedule); var line = schedule.getTransitLines().get(Id.create("bus", TransitLine.class));
        var terminal = factory.createTransitRouteStop(original.getStops().getLast().getStopFacility(), 600, 0);
        var route = factory.createTransitRoute(original.getId(), original.getRoute(), List.of(original.getStops().getFirst(), terminal), "bus");
        original.getDepartures().values().forEach(route::addDeparture); line.removeRoute(original); line.addRoute(route);
        var state = AdaptiveScheduleState.get(scenario); state.observe(BUS, 1, false, 300); state.update();
        assertEquals(0, bus(schedule).getStops().getLast().getDepartureOffset().seconds(), 0);
        var adapted = bus(state.snapshot().schedule()).getStops().getLast();
        assertEquals(900, adapted.getArrivalOffset().seconds(), 0);
        assertEquals(900, adapted.getDepartureOffset().seconds(), 0);
    }
    @Test public void disabledDsimDeterministicAndModeSelectionAreNoOps() throws Exception {
        for (String type : List.of("disabled", "dsim", "deterministic", "filtered")) {
            var scenario = scenario(); var cfg = scenario.getConfig(); var settings = ConfigUtils.addOrGetModule(cfg, AdaptiveScheduleConfigGroup.class);
            if (type.equals("disabled")) settings.setEnabled(false);
            if (type.equals("dsim")) cfg.controller().setMobsim("dsim");
            if (type.equals("deterministic")) ConfigUtils.addOrGetModule(cfg, SBBTransitConfigGroup.class).setDeterministicServiceModes(Set.of("bus", "rail"));
            if (type.equals("filtered")) settings.setModes("tram");
            var state = AdaptiveScheduleState.get(scenario); assertFalse(state.isActive()); assertSame(scenario.getTransitSchedule(), state.snapshot().schedule());
        }
    }
    @Test public void intervalFinalWindowExportsAndConfigurationRoundTrip() throws Exception {
        var scenario = scenario(); scenario.getConfig().controller().setLastIteration(7);
        var state = AdaptiveScheduleState.get(scenario); var listener = new AdaptiveScheduleListener(state);
        delay(listener, 300); listener.notifyAfterMobsim(new AfterMobsimEvent(null, 3, false)); assertEquals(0, state.snapshot().version());
        listener.notifyAfterMobsim(new AfterMobsimEvent(null, 4, false)); assertEquals(1, state.snapshot().version());
        delay(listener, 100); listener.notifyAfterMobsim(new AfterMobsimEvent(null, 7, true)); assertEquals(2, state.snapshot().version());
        listener.notifyShutdown(new ShutdownEvent(null, false, 7, null));
        Path dir = Path.of(scenario.getConfig().controller().getOutputDirectory());
        assertTrue(Files.isRegularFile(dir.resolve("original_transitSchedule.xml.gz"))); assertTrue(Files.isRegularFile(dir.resolve("adaptive_transitSchedule.xml.gz")));
        for (String name : List.of("original", "adaptive")) {
            var restored = ScenarioUtils.createScenario(ConfigUtils.createConfig());
            new org.matsim.pt.transitSchedule.api.TransitScheduleReader(restored).readFile(dir.resolve(name + "_transitSchedule.xml.gz").toString());
            assertEquals(name.equals("original") ? 600 : 700, bus(restored.getTransitSchedule()).getStops().get(1).getArrivalOffset().seconds(), 0);
        }
        var file = dir.resolve("config.xml"); ConfigUtils.writeConfig(scenario.getConfig(), file.toString());
        assertTrue(Files.readString(file).contains("operating timetable is never modified"));
        var cfg = ConfigUtils.loadConfig(file.toString(), new AdaptiveScheduleConfigGroup());
        assertTrue(ConfigUtils.addOrGetModule(cfg, AdaptiveScheduleConfigGroup.class).isEnabled());
        var invalid = new AdaptiveScheduleConfigGroup(); invalid.setLearningRate(Double.NaN); assertThrows(IllegalArgumentException.class, invalid::validate);
    }
    @Test public void existingRaptorRoutingAndTransitRoutersRefreshAndRejectMissedTrain() throws Exception {
        var scenario = scenario(); var controller = new Controler(scenario);
        controller.addOverridingModule(new SwissRailRaptorModule()); controller.addOverridingModule(new EqasimRaptorModule());
        controller.addOverridingModule(new AdaptiveScheduleModule());
        var injector = controller.getInjector(); var router = injector.getInstance(TripRouter.class).getRoutingModule("pt");
        var transit = injector.getInstance(org.matsim.pt.router.TransitRouter.class);
        assertEquals(1400, arrival(router.calcRoute(request())), 1);
        assertEquals(1400, arrival(transit.calcRoute(request())), 1);
        var state = AdaptiveScheduleState.get(scenario); var listener = new AdaptiveScheduleListener(state); delay(listener, 300); state.update();
        assertEquals(2600, arrival(router.calcRoute(request())), 1);
        assertEquals(2600, arrival(transit.calcRoute(request())), 1);
    }
    @Test public void realQsimRunCollectsTrafficDelaysAndExportsBothSchedules() throws Exception {
        var scenario = scenario(); var cfg = scenario.getConfig();
        cfg.controller().setLastIteration(1); cfg.controller().setWriteEventsInterval(0); cfg.controller().setWritePlansInterval(0);
        cfg.controller().setCreateGraphsInterval(0); cfg.qsim().setEndTime(4000);
        var settings = ConfigUtils.addOrGetModule(cfg, AdaptiveScheduleConfigGroup.class); settings.setUpdateInterval(1);
        var vehicles = scenario.getTransitVehicles(); var vf = vehicles.getFactory();
        var type = vf.createVehicleType(Id.create("bus", org.matsim.vehicles.VehicleType.class));
        type.setNetworkMode("car"); type.setMaximumVelocity(10); type.getCapacity().setSeats(40); vehicles.addVehicleType(type);
        for (var line : scenario.getTransitSchedule().getTransitLines().values()) for (var route : line.getRoutes().values())
            for (var departure : route.getDepartures().values()) {
                var vehicle = vf.createVehicle(Id.createVehicleId(line.getId() + ":" + departure.getId()), type);
                vehicles.addVehicle(vehicle); departure.setVehicleId(vehicle.getId());
            }
        var controller = new Controler(scenario);
        controller.addOverridingModule(new SwissRailRaptorModule()); controller.addOverridingModule(new EqasimRaptorModule());
        controller.addOverridingModule(new AdaptiveScheduleModule());
        controller.addOverridingModule(new ch.sbb.matsim.mobsim.qsim.SBBTransitModule());
        controller.configureQSimComponents(parts -> new ch.sbb.matsim.mobsim.qsim.pt.SBBTransitEngineQSimModule().configure(parts));
        controller.addOverridingQSimModule(new ch.sbb.matsim.mobsim.qsim.pt.SBBTransitEngineQSimModule());
        controller.run();
        var state = AdaptiveScheduleState.get(scenario); assertTrue(state.snapshot().version() > 0);
        assertTrue(bus(state.snapshot().schedule()).getStops().getLast().getArrivalOffset().seconds() > 600);
        assertEquals(600, bus(scenario.getTransitSchedule()).getStops().getLast().getArrivalOffset().seconds(), 0);
        assertTrue(Files.isRegularFile(Path.of(cfg.controller().getOutputDirectory(), "adaptive_transitSchedule.xml.gz")));
    }
    @Test public void rustAndAdaptiveControllerBindingsRefreshAnExistingTripRouter() throws Exception {
        Assume.assumeNotNull(System.getProperty("rust.router.test.library"));
        var scenario = scenario(); var settings = ConfigUtils.addOrGetModule(scenario.getConfig(), RustRoutingConfigGroup.class);
        try (var runtime = new RustRoutingRuntime(scenario, settings)) {
            var controller = new Controler(scenario);
            controller.addOverridingModule(new SwissRailRaptorModule()); controller.addOverridingModule(new EqasimRaptorModule());
            controller.addOverridingModule(new AdaptiveScheduleModule()); controller.addOverridingModule(new RustRoutingModule(runtime));
            var router = controller.getInjector().getInstance(TripRouter.class).getRoutingModule("pt");
            assertEquals(1400, arrival(router.calcRoute(request())), 1);
            var state = AdaptiveScheduleState.get(scenario); var listener = new AdaptiveScheduleListener(state);
            delay(listener, 300); state.update(); assertEquals(2600, arrival(router.calcRoute(request())), 1);
        }
    }
    @Test public void existingRustRouterRefreshesIncludingConcurrentQueriesAndClose() throws Exception {
        Assume.assumeNotNull(System.getProperty("rust.router.test.library"));
        var scenario = scenario(); var settings = ConfigUtils.addOrGetModule(scenario.getConfig(), RustRoutingConfigGroup.class);
        try (var runtime = new RustRoutingRuntime(scenario, settings)) {
            var router = runtime.createTransitRouter(); assertEquals(1400, arrival(router.calcRoute(request())), 1);
            var state = AdaptiveScheduleState.get(scenario); var listener = new AdaptiveScheduleListener(state);
            var pool = Executors.newFixedThreadPool(4);
            try {
                var jobs = new ArrayList<Callable<Double>>();
                for (int i = 0; i < 40; i++) jobs.add(() -> arrival(runtime.createTransitRouter().calcRoute(request())));
                var work = jobs.stream().map(pool::submit).toList();
                delay(listener, 300); state.update();
                for (var result : work) assertTrue(Set.of(1400.0, 2600.0).contains(result.get()));
                assertEquals(2600, arrival(router.calcRoute(request())), 1);
            } finally { pool.shutdownNow(); }
            delay(listener, 0); state.update(); assertEquals(1400, arrival(router.calcRoute(request())), 1);
        }
    }
}
