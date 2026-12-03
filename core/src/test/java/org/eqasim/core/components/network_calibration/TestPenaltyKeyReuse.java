package org.eqasim.core.components.network_calibration;
import static org.junit.Assert.*;
import java.util.Set;
import org.junit.Test;
import org.matsim.api.core.v01.*;
import org.matsim.core.network.NetworkUtils;
import org.eqasim.core.components.network_calibration.cost_calibration.*;
public class TestPenaltyKeyReuse {
    @Test public void namedKeysHaveConsistentHashAndEquality() {
        for(int c=1;c<=5;c++) for(String name:Set.of("global","Geneva centre")) {
            var key=new PenaltyGroupKey(c,name);
            assertEquals(key,new PenaltyGroupKey(c,name));
            assertEquals(key.hashCode(),new PenaltyGroupKey(c,name).hashCode());
            assertNotEquals(key,new PenaltyGroupKey(c,name+" other"));
        }
    }
    @Test public void sharedKeysStayFixedWhilePenaltyValuesCanChange() {
        var network=NetworkUtils.createNetwork();
        var a=NetworkUtils.createAndAddNode(network,Id.createNodeId("a"),new Coord(0,0));
        var b=NetworkUtils.createAndAddNode(network,Id.createNodeId("b"),new Coord(1,0));
        var link=NetworkUtils.createAndAddLink(network,Id.createLinkId("ab"),a,b,1,10,1000,1);
        link.setAllowedModes(Set.of("car"));link.getAttributes().putAttribute("osm:way:highway","residential");
        link.getAttributes().putAttribute("municipalityType","urban");
        var config=new NetworkCalibrationConfigGroup();var categorizer=new LinkCategorizer(network,config);
        var key=categorizer.getPenaltyGroupKey(link);assertEquals(new PenaltyGroupKey(5,"global"),key);
        link.setFreespeed(99);link.getAttributes().putAttribute("municipalityType","rural");
        assertSame(key,categorizer.getPenaltyGroupKey(link));
        var manager=new PenaltyManager(config,config.getCostCalibrationConfigGroup());
        manager.setPenalty(key,.2);assertEquals(.2,manager.getPenalty(categorizer.getPenaltyGroupKey(link)),0);
    }
}
