package org.eqasim.core.components.network_calibration;

import static org.junit.Assert.*;
import java.nio.file.*;
import java.util.*;
import org.junit.Test;
import org.junit.Assume;
import org.matsim.api.core.v01.*;
import org.matsim.api.core.v01.network.*;
import org.matsim.core.network.NetworkUtils;
import org.eqasim.core.components.network_calibration.cost_calibration.*;
import org.eqasim.core.components.network_calibration.freespeed_calibration.*;

public class TestNamedRegionTable {
    private String python() { String path=System.getProperty("region.test.python");Assume.assumeNotNull(path);return path; }
    private Network network() {
        Network network=NetworkUtils.createNetwork();var f=network.getFactory();
        for(int i=0;i<3;i++) {var a=f.createNode(Id.createNodeId(i*2),new Coord(i*100,0));var b=f.createNode(Id.createNodeId(i*2+1),new Coord(i*100+10,0));network.addNode(a);network.addNode(b);
            var link=f.createLink(Id.createLinkId(i),a,b);link.setAllowedModes(Set.of("car"));link.setLength(10);link.setFreespeed(10);link.setNumberOfLanes(1);link.getAttributes().putAttribute("osm:way:highway","primary");link.getAttributes().putAttribute("municipalityType",i==0?"urban":"rural");network.addLink(link);}
        return network;
    }
    private void fixture(Path file) throws Exception {
        Path script=Files.createTempFile("regions-fixture", ".py");
        Files.writeString(script,"""
            import geopandas as gpd,sys
            from shapely.geometry import box
            g=gpd.GeoDataFrame({'name':['city','global'],'primary':[1.2,1.0],
                'primary_min':[0.6,0.5],'primary_max':[1.8,1.3]},geometry=[box(-10,-10,120,10),None],crs='EPSG:2056')
            if sys.argv[1].endswith('gpkg'): g.to_file(sys.argv[1],layer='regions',driver='GPKG',index=False)
            else: g.to_parquet(sys.argv[1],index=False)
            """);
        Process p=new ProcessBuilder(python(),script.toString(),file.toString()).inheritIO().start();assertEquals(0,p.waitFor());
    }
    @Test public void namedGroupsRoundtripBothFormatsAndIgnoreUrbanSplit() throws Exception {
        for(String extension:List.of(".gpkg",".parquet")) {
            Path dir=Files.createTempDirectory("named-regions");Path input=dir.resolve("regions"+extension);fixture(input);
            Network network=network();
            var table=RegionTable.load(input.toString(),python(),"EPSG:2056",network,true);
            assertEquals("city",table.region(network.getLinks().get(Id.createLinkId(0))));
            assertEquals("global",table.region(network.getLinks().get(Id.createLinkId(2))));
            assertEquals(1.2,table.initial("city",2),0);assertEquals(1.8,table.maximum("city",2,true),0);
            Path output=dir.resolve("output"+extension);
            table.releaseAssignments();
            table.write(output.toString(),(name,c)->name.equals("city") && c==2?1.5:1.0,true);
            var reread=RegionTable.load(output.toString(),python(),"EPSG:2056",network,true);
            assertEquals(1.5,reread.initial("city",2),0);assertEquals(1.8,reread.maximum("city",2,true),0);
            var config=new NetworkCalibrationConfigGroup();config.setActivate(true);config.setObjective("freespeed");
            var speed=config.getFreeSpeedCalibrationConfigGroup();speed.setRegionsFile(input.toString());speed.setRegionIoPython(python());
            // A standalone categorizer uses the same explicit coordinate system as the table.
            var matsim=org.matsim.core.config.ConfigUtils.createConfig();matsim.global().setCoordinateSystem("EPSG:2056");config.applyContext(matsim);
            var categorizer=new LinkCategorizer(network,config);
            var first=categorizer.getFreespeedCalibrationKey(network.getLinks().get(Id.createLinkId(0)));
            assertEquals(first,categorizer.getFreespeedCalibrationKey(network.getLinks().get(Id.createLinkId(1))));
            assertEquals("primary_city",first.toString());
            network.getLinks().get(Id.createLinkId(0)).setFreespeed(99);
            assertSame(first,categorizer.getFreespeedCalibrationKey(network.getLinks().get(Id.createLinkId(0))));
            config.setCalibrate("freespeed");
            var manager=new FreespeedFactorManager(config,speed);manager.loadFactors(Map.of(first,9.0));assertEquals(1.8,manager.getFactor(first),0);
            config.setCalibrate("freespeed");speed.setMinTripsPerGroup(3);
            var sparseManager=new FreespeedFactorManager(config,speed);sparseManager.loadFactors(Map.of(first,1.2));
            var sparse=new FreespeedFactorManager.GroupStats(speed);sparse.addStat(100,100,1,100,10);
            sparseManager.updateFactors(Map.of(first,sparse),0);
            assertEquals(sparseManager.getFactor(new FreespeedCalibrationKey(2,"global")),sparseManager.getFactor(first),0);
            var cost=config.getCostCalibrationConfigGroup();cost.setRegionsFile(input.toString());cost.setRegionIoPython(python());cost.loadRegions(network,"EPSG:2056");
            var penalties=new PenaltyManager(config,cost);var penaltyKey=new PenaltyGroupKey(2,"city");penalties.setPenalty(penaltyKey,9);assertEquals(1.8,penalties.getPenalty(penaltyKey),0);
        }
    }
    @Test public void defaultGlobalAndNewConfigSchema() {
        var table=new RegionTable();assertEquals(Set.of("global"),table.names());
        assertEquals(.25,table.maximum("global",1,false),0);
        assertEquals("eqasim:networkParameters",NetworkCalibrationConfigGroup.GROUP_NAME);
        assertFalse(new FreeSpeedCalibrationConfigGroup().getParams().containsKey("factorsFile"));
        assertFalse(new CostCalibrationConfigGroup().getParams().containsKey("maxPenalty"));
        assertTrue(new FreeSpeedCalibrationConfigGroup().getParams().containsKey("regionsFile"));
    }

    @Test public void sparsePenaltyStationsUseTheGlobalRoadGroup() throws Exception {
        Network network=network();
        var config=new NetworkCalibrationConfigGroup();config.setActivate(true);config.setObjective("penalty");config.setCalibrate("penalty");
        Path counts=Files.createTempFile("named-region-counts", ".csv");
        Files.writeString(counts,"linkId,count,weight\n0,100,1\n2,100,1\n");config.setCountsFile(counts.toString());
        var categorizer=new LinkCategorizer(network,config) {
            @Override public PenaltyGroupKey getPenaltyGroupKey(Link link) {
                return new PenaltyGroupKey(2,link.getId().toString().equals("2")?"global":"city");
            }
        };
        var keys=new PenaltyKeyManager(config,config.getCostCalibrationConfigGroup(),network,categorizer);
        assertEquals(new PenaltyGroupKey(2,"global"),keys.toCalibrationKey(new PenaltyGroupKey(2,"city")));
    }
}
