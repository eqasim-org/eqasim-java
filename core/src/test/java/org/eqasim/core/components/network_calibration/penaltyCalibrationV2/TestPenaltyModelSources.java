package org.eqasim.core.components.network_calibration.penaltyCalibrationV2;

import java.util.*;
import org.eqasim.core.components.network_calibration.*;
import org.eqasim.core.components.network_calibration.cost_calibration.*;
import org.eqasim.core.components.network_calibration.Processors.*;
import org.junit.*;
import org.junit.rules.TemporaryFolder;
import org.matsim.api.core.v01.*;
import org.matsim.core.network.NetworkUtils;
import org.matsim.core.controler.OutputDirectoryHierarchy;
import static org.junit.Assert.*;
import static org.mockito.Mockito.*;

public class TestPenaltyModelSources {
    @Rule public TemporaryFolder temporary = new TemporaryFolder();

    @Test public void fixedNetworkOverridesJsonPerLinkButCalibrationRestoresJson() throws Exception {
        var network = NetworkUtils.createNetwork();
        var a = NetworkUtils.createAndAddNode(network, Id.createNodeId("a"), new Coord(0,0));
        var b = NetworkUtils.createAndAddNode(network, Id.createNodeId("b"), new Coord(100,0));
        for (int i=0;i<2;i++) {
            var link=NetworkUtils.createAndAddLink(network, Id.createLinkId(i),a,b,100,10,1000,1);
            link.setAllowedModes(Set.of("car"));
            link.getAttributes().putAttribute("osm:way:highway","primary");
            link.getAttributes().putAttribute("city_center_score",3);
        }
        var config=new NetworkCalibrationConfigGroup(); config.setActivate(true); config.setObjective("penalty");
        var cost=config.getCostCalibrationConfigGroup(); cost.setVersion("v2");
        var path=temporary.getRoot().toPath().resolve("model.json");
        Map<String,Double> roads=new LinkedHashMap<>(); RegionTable.ROADS.forEach(road->roads.put(road,.1));
        new PenaltyModelFile(1,"calibration-model",roads,.06,Map.of(),Map.of()).write(path);
        cost.getFeatureConfig().setCoefficientsFile(path.toString());
        var categorizer=new LinkCategorizer(network,config);
        var keys=mock(PenaltyKeyManager.class);
        when(keys.toCalibrationKey(any(PenaltyGroupKey.class))).thenAnswer(call->call.getArgument(0));
        var stored=network.getLinks().get(Id.createLinkId(0));
        stored.getAttributes().putAttribute("penalty",0.0); // Zero is present and must win.
        var io=mock(OutputDirectoryHierarchy.class);
        when(io.getOutputFilename(anyString())).thenAnswer(call->temporary.getRoot().toPath().resolve((String)call.getArgument(0)).toString());
        var fixed=new FeaturePenaltiesAdapter(network,config,categorizer,keys,()->null,()->null,io,1);
        assertEquals(0,fixed.computePenalty(stored),0);
        stored.getAttributes().putAttribute("penalty",.4);
        assertEquals(4,fixed.computePenalty(stored),0); // Exact replay, above default model bound .25.
        stored.getAttributes().putAttribute("penalty",0.0);
        assertEquals(1.6,fixed.computePenalty(network.getLinks().get(Id.createLinkId(1))),1e-6);
        fixed.notifyShutdown(new org.matsim.core.controler.events.ShutdownEvent(null,false,0,null));
        var exported=temporary.getRoot().toPath().resolve("final_penalty_v2_model.json");
        assertEquals("fallback-model",PenaltyModelFile.read(exported).purpose());
        config.setCalibrate("penalty");
        var counts=mock(CountsProcessor.class);when(counts.linkIds()).thenReturn(Set.of());
        var calibrated=new FeaturePenaltiesAdapter(network,config,categorizer,keys,()->counts,
                ()->mock(FlowProcessor.class),mock(OutputDirectoryHierarchy.class),1);
        assertEquals(1.6,calibrated.computePenalty(stored),1e-6);
        cost.getFeatureConfig().setCoefficientsFile(exported.toString());
        var fromNetwork=new FeaturePenaltiesAdapter(network,config,categorizer,keys,()->counts,
                ()->mock(FlowProcessor.class),mock(OutputDirectoryHierarchy.class),1);
        assertEquals(.8,fromNetwork.computePenalty(stored),1e-6);
        cost.setResetPenaltiesToZeros(true);
        var reset=new FeaturePenaltiesAdapter(network,config,categorizer,keys,()->counts,
                ()->mock(FlowProcessor.class),mock(OutputDirectoryHierarchy.class),1);
        assertEquals(0,reset.computePenalty(stored),0);
    }
}
