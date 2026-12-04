package org.eqasim.core.components.network_calibration.penaltyCalibrationV2;

import java.nio.file.Files;
import java.util.Set;
import org.eqasim.core.components.network_calibration.LinkCategorizer;
import org.eqasim.core.components.network_calibration.NetworkCalibrationConfigGroup;
import org.eqasim.core.components.network_calibration.RegionTable;
import org.eqasim.core.components.network_calibration.Processors.CountsProcessor;
import org.eqasim.core.components.network_calibration.Processors.FlowProcessor;
import org.eqasim.core.components.network_calibration.cost_calibration.PenaltyGroupKey;
import org.eqasim.core.components.network_calibration.cost_calibration.PenaltyKeyManager;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.matsim.api.core.v01.Coord;
import org.matsim.api.core.v01.Id;
import org.matsim.api.core.v01.network.Link;
import org.matsim.core.controler.OutputDirectoryHierarchy;
import org.matsim.core.controler.events.IterationEndsEvent;
import org.matsim.core.network.NetworkUtils;
import static org.junit.Assert.*;
import static org.mockito.Mockito.*;

public class TestFeaturePenaltiesAdapter {
    @Rule public TemporaryFolder temporary = new TemporaryFolder();

    private org.matsim.api.core.v01.network.Network network() {
        var network = NetworkUtils.createNetwork();
        var a = NetworkUtils.createAndAddNode(network, Id.createNodeId("a"), new Coord(0, 0));
        var b = NetworkUtils.createAndAddNode(network, Id.createNodeId("b"), new Coord(100, 0));
        for (int i = 0; i < 2; i++) {
            var link = NetworkUtils.createAndAddLink(network, Id.createLinkId(i), a, b, 100, 10, 1000, 1);
            link.setAllowedModes(Set.of("car"));
            link.getAttributes().putAttribute("osm:way:highway", "primary");
            link.getAttributes().putAttribute("city_center_score", i * 3);
            link.getAttributes().putAttribute("penalty", .1);
        }
        return network;
    }

    private PenaltyKeyManager keys() {
        var keys = mock(PenaltyKeyManager.class);
        when(keys.toCalibrationKey(any(PenaltyGroupKey.class))).thenAnswer(call -> call.getArgument(0));
        return keys;
    }

    private OutputDirectoryHierarchy output() {
        var io = mock(OutputDirectoryHierarchy.class);
        when(io.getIterationFilename(anyInt(), anyString())).thenAnswer(call -> temporary.getRoot().toPath()
                .resolve(call.getArgument(0) + "_" + call.getArgument(1)).toString());
        when(io.getOutputFilename(anyString())).thenAnswer(call -> temporary.getRoot().toPath().resolve((String) call.getArgument(0)).toString());
        return io;
    }

    @Test public void readsAndValidatesOrdinalCenterScores() {
        var link = network().getLinks().get(Id.createLinkId(0));
        for (Object score : new Object[]{0, 1L, 2.0, "3"}) {
            link.getAttributes().putAttribute("city_center_score", score);
            assertEquals(Integer.parseInt(score.toString().replace(".0", "")), FeaturePenaltiesAdapter.cityCenterScore(link));
        }
        for (Object score : new Object[]{-1, 4, .5, "urban", Double.NaN}) {
            link.getAttributes().putAttribute("city_center_score", score);
            assertThrows(IllegalArgumentException.class, () -> FeaturePenaltiesAdapter.cityCenterScore(link));
        }
        link.getAttributes().removeAttribute("city_center_score");
        assertEquals(0, FeaturePenaltiesAdapter.cityCenterScore(link));
    }

    @Test public void migratesSharedRegionalOffsetsWithoutMaskingIncompletePerRoadMetadata() {
        var table = mock(RegionTable.class);
        when(table.metadata(anyString(), anyString())).thenReturn(null);
        when(table.metadata("city", "v2_region_offset")).thenReturn(.04);
        for (String road : RegionTable.ROADS) {
            var definition = new FeaturePenaltyModel.Coefficient("unused", "city", "v2_region_offset_" + road);
            assertEquals(.04, FeaturePenaltiesAdapter.readRegionalCoefficient(table, definition), 0);
        }
        when(table.metadata("city", "v2_region_offset_primary")).thenReturn(.09);
        assertEquals(.09, FeaturePenaltiesAdapter.readRegionalCoefficient(table,
                new FeaturePenaltyModel.Coefficient("unused", "city", "v2_region_offset_primary")), 0);
        assertNull(FeaturePenaltiesAdapter.readRegionalCoefficient(table,
                new FeaturePenaltyModel.Coefficient("unused", "city", "v2_region_offset_secondary")));
        when(table.metadata("city", "v2_region_offset_secondary")).thenReturn(0.0);
        assertEquals(0, FeaturePenaltiesAdapter.readRegionalCoefficient(table,
                new FeaturePenaltyModel.Coefficient("unused", "city", "v2_region_offset_secondary")), 0);
    }

    @Test public void fixedReplayNeedsNeitherCountsNorCenterMetadataAndAppliesRampMultiplierOnce() {
        var network = network();
        var config = new NetworkCalibrationConfigGroup(); config.setActivate(true); config.setObjective("penalty");
        config.getCostCalibrationConfigGroup().setVersion("v2");
        config.getCostCalibrationConfigGroup().setRampFactor(2);
        var link = network.getLinks().get(Id.createLinkId(0));
        link.getAttributes().putAttribute("osm:way:highway", "primary_link");
        link.getAttributes().putAttribute("city_center_score", "not needed for replay");
        var adapter = new FeaturePenaltiesAdapter(network, config, new LinkCategorizer(network, config), keys(),
                () -> { throw new AssertionError("No counts needed"); }, () -> { throw new AssertionError("No flows needed"); }, output(), 1);
        assertEquals(2, adapter.computePenalty(link), 1e-12);
        adapter.disable(); assertEquals(0, adapter.computePenalty(link), 0);
        adapter.enable(); assertEquals(2, adapter.computePenalty(link), 1e-12);
        adapter.notifyIterationEnds(new IterationEndsEvent(null, 0, true));
        assertEquals(.1, link.getAttributes().getAttribute("penalty"));
    }

    @Test public void smoothsNormalIterationsAndPersistsIndividualFactorsBeforeOutput() throws Exception {
        var network = network();
        var config = new NetworkCalibrationConfigGroup(); config.setActivate(true); config.setObjective("penalty"); config.setCalibrate("penalty");
        var cost = config.getCostCalibrationConfigGroup(); cost.setVersion("v2"); cost.setWarmupIterations(2); cost.setEndIteration(2);
        var counts = mock(CountsProcessor.class);
        when(counts.linkIds()).thenReturn(network.getLinks().keySet());
        when(counts.getLinkCounts(any())).thenReturn(100F);
        when(counts.getWeight(any())).thenReturn(1F);
        var flows = mock(FlowProcessor.class);
        var adapter = new FeaturePenaltiesAdapter(network, config, new LinkCategorizer(network, config), keys(),
                () -> counts, () -> flows, output(), .1);
        var outside = network.getLinks().get(Id.createLinkId(0));
        var center = network.getLinks().get(Id.createLinkId(1));
        when(flows.getTotalLinkFlow(any())).thenReturn(10.0); // 100 after sample expansion.
        adapter.notifyIterationEnds(new IterationEndsEvent(null, 0, false));
        assertEquals(1, adapter.computePenalty(outside), 1e-6);
        when(flows.getTotalLinkFlow(outside.getId())).thenReturn(0.0);
        when(flows.getTotalLinkFlow(center.getId())).thenReturn(40.0);
        adapter.notifyIterationEnds(new IterationEndsEvent(null, 1, false));
        assertEquals(1, adapter.computePenalty(outside), 1e-6);
        adapter.notifyIterationEnds(new IterationEndsEvent(null, 2, true));
        assertTrue(adapter.computePenalty(outside) < 1);
        assertTrue(adapter.computePenalty(center) > 1);
        for (Link link : network.getLinks().values()) {
            double factor = (double) link.getAttributes().getAttribute("penalty");
            assertTrue(factor >= 0 && factor <= .25 + 1e-7);
            assertEquals(factor * 10, adapter.computePenalty(link), 1e-8);
        }
        var diagnostics = Files.readString(temporary.getRoot().toPath().resolve("2_penalty_v2_stations.csv"));
        assertTrue(diagnostics.contains(";100.0;49.0;"));
        double previous = adapter.computePenalty(center);
        when(flows.getTotalLinkFlow(any())).thenReturn(0.0);
        adapter.notifyIterationEnds(new IterationEndsEvent(null, 3, false));
        assertEquals(previous, adapter.computePenalty(center), 0);
        verify(flows, times(3)).updateAndSaveCounts(any());
    }
}
