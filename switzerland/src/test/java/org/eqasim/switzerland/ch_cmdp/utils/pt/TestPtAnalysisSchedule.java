package org.eqasim.switzerland.ch_cmdp.utils.pt;

import static org.junit.Assert.*;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.lang.reflect.Proxy;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.zip.GZIPInputStream;

import org.eqasim.switzerland.ch_cmdp.utils.pt.PtAnalysisConfigGroup.OutputIterations;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.matsim.api.core.v01.Id;
import org.matsim.api.core.v01.events.LinkEnterEvent;
import org.matsim.api.core.v01.events.PersonEntersVehicleEvent;
import org.matsim.core.config.ConfigUtils;
import org.matsim.core.controler.MatsimServices;
import org.matsim.core.controler.OutputDirectoryHierarchy;
import org.matsim.core.controler.OutputDirectoryHierarchy.OverwriteFileSetting;
import org.matsim.core.controler.events.IterationEndsEvent;
import org.matsim.core.controler.events.IterationStartsEvent;
import org.matsim.core.api.experimental.events.EventsManager;
import org.matsim.core.config.Config;
import org.matsim.core.events.EventsUtils;
import org.matsim.core.config.groups.ControllerConfigGroup.CompressionType;
import org.matsim.api.core.v01.events.PersonLeavesVehicleEvent;
import org.matsim.core.api.experimental.events.VehicleArrivesAtFacilityEvent;
import org.matsim.core.api.experimental.events.VehicleDepartsAtFacilityEvent;
import org.matsim.pt.transitSchedule.api.TransitStopFacility;

public class TestPtAnalysisSchedule {
    @Rule public TemporaryFolder temporary = new TemporaryFolder();

    @Test public void iterationsOfTheOutputs() {
        assertEquals(List.of(10), active(OutputIterations.LAST_ITERATION, 10));
        assertEquals(List.of(5, 10), active(new PtAnalysisConfigGroup().getPassengerCounts(), 10));
        assertEquals(List.of(0, 1, 2, 3), active(new OutputIterations(1, false, false), 3));
        assertEquals(List.of(0, 4, 8, 10), active(new OutputIterations(4, false, true), 10));
        assertEquals(List.of(), active(new OutputIterations(0, false, false), 10));
        assertFalse(new OutputIterations(0, false, false).isEnabled());
        assertThrows(IllegalArgumentException.class, () -> new PtAnalysisConfigGroup().setLinkVolumesInterval(-1));
    }

    @Test public void configReadsTheIterations() {
        var config = ConfigUtils.createConfig();
        var group = PtAnalysisConfigGroup.get(config);
        group.addParam("linkVolumesInterval", "10");
        group.addParam("linkVolumesAtLastIteration", "false");
        group.addParam("passengerCountsAtMidpoint", "false");
        assertEquals(new OutputIterations(10, false, false), group.getLinkVolumes());
        assertEquals(new OutputIterations(0, false, true), group.getPassengerCounts());
    }

    /** Every 2 iterations up to 5: 0, 2, 4 in their iteration directories, 5 in the output directory. */
    @Test public void linkVolumesAtAnIntervalAreWrittenPerIterationWithoutCarryOver() throws Exception {
        int last = 5;
        var config = ConfigUtils.createConfig();
        config.controller().setLastIteration(last);
        var events = EventsUtils.createEventsManager();
        Path root = temporary.getRoot().toPath();
        var services = services(config, events, root);

        var bus = Id.createVehicleId("bus");
        var handler = new PTLinkVolumesHandler(Map.of(bus,
                new TransitTripInfo("line", "Line", "route", "departure", "A->B", "A->B")));
        var analyser = new PTLinkVolumesAnalyser(handler, new OutputIterations(2, false, true));
        for (int iteration = 0; iteration <= last; iteration++) {
            analyser.notifyIterationStarts(new IterationStartsEvent(services, iteration, iteration == last));
            events.initProcessing();
            events.processEvent(new PersonEntersVehicleEvent(10, Id.createPersonId("pt_driver"), bus));
            for (int i = 0; i <= iteration; i++) {
                events.processEvent(new PersonEntersVehicleEvent(10, Id.createPersonId("p" + i), bus));
            }
            events.processEvent(new PersonEntersVehicleEvent(10, Id.createPersonId("p"), Id.createVehicleId("car")));
            events.processEvent(new LinkEnterEvent(100, bus, Id.createLinkId("l")));
            events.processEvent(new LinkEnterEvent(100, Id.createVehicleId("car"), Id.createLinkId("l")));
            events.finishProcessing();
            analyser.notifyIterationEnds(new IterationEndsEvent(services, iteration, iteration == last));
        }
        for (int iteration : List.of(0, 2, 4)) {
            Path file = root.resolve("ITERS/it." + iteration).resolve(iteration + "." + PTLinkVolumesAnalyser.PT_FILE_NAME);
            assertEquals(List.of("00:00;l;line;Line;route;A->B;A->B;" + (iteration + 1)), rows(file));
        }
        for (int iteration : List.of(1, 3, 5)) {
            assertFalse(Files.exists(root.resolve("ITERS/it." + iteration)));
        }
        assertEquals(List.of("00:00;l;line;Line;route;A->B;A->B;6"),
                rows(root.resolve(PTLinkVolumesAnalyser.PT_FILE_NAME)));
    }

    /** The default passenger counts: at the midpoint, in its iteration directory, and at the last iteration. */
    @Test public void passengerCountsByDefaultAtMidpointAndLastIteration() throws Exception {
        int last = 4;
        var config = ConfigUtils.createConfig();
        config.controller().setLastIteration(last);
        var events = EventsUtils.createEventsManager();
        Path root = temporary.getRoot().toPath();
        var services = services(config, events, root);
        var bus = Id.createVehicleId("bus");
        var stop = Id.create("stop", TransitStopFacility.class);
        var counter = new PTPassengerCountingHandler(Map.of(bus,
                new TransitTripInfo("line", "Line", "route", "departure", "A->B", "A->B")));
        var analyser = new PTPassengerAnalyser(counter, PtAnalysisConfigGroup.get(config).getPassengerCounts());
        for (int iteration = 0; iteration <= last; iteration++) {
            analyser.notifyIterationStarts(new IterationStartsEvent(services, iteration, iteration == last));
            events.initProcessing();
            events.processEvent(new VehicleArrivesAtFacilityEvent(100, bus, stop, 0));
            for (int i = 0; i <= iteration; i++) {
                events.processEvent(new PersonEntersVehicleEvent(101, Id.createPersonId("p" + i), bus));
            }
            events.processEvent(new PersonLeavesVehicleEvent(102, Id.createPersonId("p0"), bus));
            events.processEvent(new VehicleDepartsAtFacilityEvent(110, bus, stop, 0));
            events.processEvent(new PersonEntersVehicleEvent(120, Id.createPersonId("late"), bus)); // not at a stop
            events.finishProcessing();
            analyser.notifyIterationEnds(new IterationEndsEvent(services, iteration, iteration == last));
        }
        assertEquals(List.of("00:00;stop;line;Line;route;A->B;A->B;bus;3;1"),
                rows(root.resolve("ITERS/it.2/2." + PTPassengerAnalyser.PT_FILE_NAME)));
        assertEquals(List.of("00:00;stop;line;Line;route;A->B;A->B;bus;5;1"),
                rows(root.resolve(PTPassengerAnalyser.PT_FILE_NAME)));
        for (int iteration : List.of(0, 1, 3, 4)) {
            assertFalse(Files.exists(root.resolve("ITERS/it." + iteration)));
        }
    }

    /** The services the analysers use: the config, the events and the output directory. */
    private static MatsimServices services(Config config, EventsManager events, Path root) {
        var output = new OutputDirectoryHierarchy(root.toString(), OverwriteFileSetting.overwriteExistingFiles,
                CompressionType.gzip);
        return (MatsimServices) Proxy.newProxyInstance(MatsimServices.class.getClassLoader(),
                new Class<?>[] { MatsimServices.class }, (proxy, method, arguments) -> switch (method.getName()) {
                    case "getConfig" -> config;
                    case "getEvents" -> events;
                    case "getControlerIO" -> output;
                    default -> throw new UnsupportedOperationException(method.getName());
                });
    }

    private static List<Integer> active(OutputIterations iterations, int last) {
        List<Integer> active = new ArrayList<>();
        for (int iteration = 0; iteration <= last; iteration++) {
            if (iterations.isActive(iteration, last)) {
                active.add(iteration);
            }
        }
        return active;
    }

    private static List<String> rows(Path file) throws Exception {
        try (var reader = new BufferedReader(new InputStreamReader(new GZIPInputStream(Files.newInputStream(file)),
                StandardCharsets.UTF_8))) {
            return reader.lines().skip(1).toList();
        }
    }
}
