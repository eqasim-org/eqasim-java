package org.eqasim.core.components.network_calibration.penaltyCalibrationV2;

import java.nio.file.Files;
import java.util.Set;
import org.eqasim.core.components.config.EqasimConfigGroup;
import org.eqasim.core.components.flow.FlowConfigGroup;
import org.eqasim.core.components.flow.FlowModule;
import org.eqasim.core.components.network_calibration.LinkCategorizer;
import org.eqasim.core.components.network_calibration.NetworkCalibrationConfigGroup;
import org.eqasim.core.components.network_calibration.NetworkCalibrationModule;
import org.eqasim.core.components.network_calibration.Processors.FlowProcessor;
import org.eqasim.core.components.network_calibration.cost_calibration.LinkPenaltyCalibration;
import org.eqasim.core.components.network_calibration.cost_calibration.PenaltyKeyManager;
import org.eqasim.core.simulation.policies.routing.RoutingPenalty;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.matsim.api.core.v01.Coord;
import org.matsim.api.core.v01.Id;
import org.matsim.core.config.ConfigUtils;
import org.matsim.core.controler.AbstractModule;
import org.matsim.core.controler.Controler;
import org.matsim.core.mobsim.framework.Mobsim;
import org.matsim.core.network.NetworkUtils;
import org.matsim.core.network.io.MatsimNetworkReader;
import org.matsim.core.scenario.ScenarioUtils;
import static org.junit.Assert.*;
import static org.mockito.Mockito.*;

public class TestFeaturePenaltyOutput {
    @Rule public TemporaryFolder temporary = new TemporaryFolder();

    @Test public void realControllerWritesIndividualFactorsBeforeShutdownAndReplaysWithoutRegionFiles() throws Exception {
        var parent = new NetworkCalibrationConfigGroup();
        parent.setActivate(true); parent.setObjective("penalty"); parent.setCalibrate("penalty"); parent.setCorrectCapacities(false);
        var cost = parent.getCostCalibrationConfigGroup(); cost.setVersion("v2");
        cost.setWarmupIterations(0); cost.setUpdateInterval(1); cost.setUpdateIntervalIncreasePeriod(0); cost.setEndIteration(2);
        var counts = temporary.newFile("counts.csv").toPath();
        Files.writeString(counts, "linkId,count,weight\n0,100,1\n1,100,1\n");
        parent.setCountsFile(counts.toString());
        var eqasim = new EqasimConfigGroup(); eqasim.setSampleSize(1);
        var config = ConfigUtils.createConfig(parent, eqasim, new FlowConfigGroup());
        var output = temporary.getRoot().toPath().resolve("simulation");
        config.controller().setOutputDirectory(output.toString());
        config.controller().setLastIteration(2);
        config.controller().setCreateGraphs(false);
        config.controller().setWriteEventsInterval(0);
        config.controller().setWritePlansInterval(0);
        config.controller().setCompressionType(org.matsim.core.config.groups.ControllerConfigGroup.CompressionType.gzip);
        var scenario = ScenarioUtils.createScenario(config);
        var network = scenario.getNetwork();
        var a = NetworkUtils.createAndAddNode(network, Id.createNodeId("a"), new Coord(0, 0));
        var b = NetworkUtils.createAndAddNode(network, Id.createNodeId("b"), new Coord(100, 0));
        for (int i = 0; i < 2; i++) {
            var link = NetworkUtils.createAndAddLink(network, Id.createLinkId(i), i == 0 ? a : b, i == 0 ? b : a, 100, 10, 1000, 1);
            link.setAllowedModes(Set.of("car"));
            link.getAttributes().putAttribute("osm:way:highway", "primary");
            link.getAttributes().putAttribute("city_center_score", i * 3);
            link.getAttributes().putAttribute("penalty", .1);
        }
        var flows = mock(FlowProcessor.class);
        when(flows.getTotalLinkFlow(Id.createLinkId(0))).thenReturn(50.0);
        when(flows.getTotalLinkFlow(Id.createLinkId(1))).thenReturn(200.0);
        var controller = new Controler(scenario);
        controller.addOverridingModule(new FlowModule());
        controller.addOverridingModule(new NetworkCalibrationModule());
        controller.addOverridingModule(new AbstractModule() {
            @Override public void install() {
                bind(org.matsim.contribs.discrete_mode_choice.replanning.TripListConverter.class)
                        .toInstance(mock(org.matsim.contribs.discrete_mode_choice.replanning.TripListConverter.class));
                bind(FlowProcessor.class).toInstance(flows);
                bind(RoutingPenalty.class).toInstance((link, person, time, base) -> 0);
                bind(Mobsim.class).toInstance(() -> { });
            }
        });
        controller.run();
        var saved = NetworkUtils.createNetwork();
        new MatsimNetworkReader(saved).readFile(output.resolve("output_network.xml.gz").toString());
        var calibrated = controller.getInjector().getInstance(LinkPenaltyCalibration.class);
        var replayConfig = new NetworkCalibrationConfigGroup(); replayConfig.setActivate(true); replayConfig.setObjective("penalty");
        replayConfig.getCostCalibrationConfigGroup().setVersion("v2");
        var categorizer = new LinkCategorizer(saved, replayConfig);
        var replay = new FeaturePenaltiesAdapter(saved, replayConfig, categorizer,
                new PenaltyKeyManager(replayConfig, replayConfig.getCostCalibrationConfigGroup(), saved, categorizer),
                () -> { throw new AssertionError("No counts on restart"); }, () -> null, null, 1);
        double low = (double) saved.getLinks().get(Id.createLinkId(0)).getAttributes().getAttribute("penalty");
        double high = (double) saved.getLinks().get(Id.createLinkId(1)).getAttributes().getAttribute("penalty");
        assertTrue(high > low);
        for (var link : saved.getLinks().values()) {
            assertEquals(calibrated.computePenalty(network.getLinks().get(link.getId())), replay.computePenalty(link), 1e-8);
        }
        assertTrue(Files.exists(output.resolve("final_penalty_v2_coefficients.csv")));
        verify(flows, times(3)).updateAndSaveCounts(any());
    }
}
