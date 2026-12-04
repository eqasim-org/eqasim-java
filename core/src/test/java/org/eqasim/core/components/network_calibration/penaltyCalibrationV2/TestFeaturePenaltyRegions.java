package org.eqasim.core.components.network_calibration.penaltyCalibrationV2;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Set;
import org.eqasim.core.components.network_calibration.LinkCategorizer;
import org.eqasim.core.components.network_calibration.NetworkCalibrationConfigGroup;
import org.eqasim.core.components.network_calibration.RegionTable;
import org.eqasim.core.components.network_calibration.cost_calibration.PenaltyKeyManager;
import org.junit.Assume;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.matsim.api.core.v01.Coord;
import org.matsim.api.core.v01.Id;
import org.matsim.core.config.ConfigUtils;
import org.matsim.core.controler.OutputDirectoryHierarchy;
import org.matsim.core.controler.events.ShutdownEvent;
import org.matsim.core.network.NetworkUtils;
import static org.junit.Assert.*;
import static org.mockito.Mockito.*;

public class TestFeaturePenaltyRegions {
    @Rule public TemporaryFolder temporary = new TemporaryFolder();

    @Test public void bothFormatsRestoreCoefficientsAndSparseFallbackExactly() throws Exception {
        String python = System.getProperty("region.test.python");
        Assume.assumeNotNull(python);
        Path script = temporary.newFile("regions.py").toPath();
        Files.writeString(script, """
                import geopandas as gpd,sys
                from shapely.geometry import box
                roads=['motorway','primary','secondary','tertiary','residential']
                values={'name':['city','global'],'primary':[.1,.1],'primary_max':[.02,.25],
                    'v2_city_center':[None,.12],'v2_region_offset':[.03,None], 'v2_fallback_primary':[1,0]}
                for road in roads:
                    values['v2_road_'+road]=[None,{'primary':.08,'secondary':.04,'residential':.05}.get(road,0)]
                    values['v2_region_offset_'+road]=[{'primary':.07,'secondary':.03,'residential':-.02}.get(road,0),None]
                g=gpd.GeoDataFrame(values,geometry=[box(-10,-10,110,10),None],crs='EPSG:2056')
                if sys.argv[1].endswith('.gpkg'): g.to_file(sys.argv[1],layer='regions',driver='GPKG',index=False)
                else: g.to_parquet(sys.argv[1],index=False)
                """);
        for (String extension : List.of(".gpkg", ".parquet")) {
            Path source = temporary.getRoot().toPath().resolve("input" + extension);
            Process process = new ProcessBuilder(python, script.toString(), source.toString()).inheritIO().start();
            assertEquals(0, process.waitFor());
            var network = NetworkUtils.createNetwork();
            for (int i = 0; i < 4; i++) {
                double x = i == 1 ? 1000 : 0;
                var a = NetworkUtils.createAndAddNode(network, Id.createNodeId(i + "a"), new Coord(x, 0));
                var b = NetworkUtils.createAndAddNode(network, Id.createNodeId(i + "b"), new Coord(x + 100, 0));
                var link = NetworkUtils.createAndAddLink(network, Id.createLinkId(i), a, b, 100, 10, 1000, 1);
                link.setAllowedModes(Set.of("car"));
                link.getAttributes().putAttribute("osm:way:highway", i == 2 ? "secondary" : i == 3 ? "residential" : "primary");
                link.getAttributes().putAttribute("city_center_score", i == 0 || i == 2 ? 3 : 0);
            }
            var config = new NetworkCalibrationConfigGroup(); config.setActivate(true); config.setObjective("penalty");
            var cost = config.getCostCalibrationConfigGroup(); cost.setVersion("v2");
            cost.setRegionsFile(source.toString()); cost.setRegionIoPython(python);
            var matsim = ConfigUtils.createConfig(); matsim.global().setCoordinateSystem("EPSG:2056"); config.applyContext(matsim);
            var categorizer = new LinkCategorizer(network, config);
            var keys = new PenaltyKeyManager(config, cost, network, categorizer);
            var io = mock(OutputDirectoryHierarchy.class);
            when(io.getOutputFilename(anyString())).thenAnswer(call -> temporary.getRoot().toPath().resolve((String) call.getArgument(0)).toString());
            var adapter = new FeaturePenaltiesAdapter(network, config, categorizer, keys,
                    () -> { throw new AssertionError("No counts"); }, () -> { throw new AssertionError("No flows"); }, io, 1);
            var center = network.getLinks().get(Id.createLinkId(0));
            var outside = network.getLinks().get(Id.createLinkId(1));
            assertEquals(2, adapter.computePenalty(center), 1e-6); // Saved fallback uses global bounds, not city's .02 maximum.
            assertEquals(.8, adapter.computePenalty(outside), 1e-6);
            assertEquals(1.9, adapter.computePenalty(network.getLinks().get(Id.createLinkId(2))), 1e-6);
            assertEquals(.3, adapter.computePenalty(network.getLinks().get(Id.createLinkId(3))), 1e-6);
            adapter.notifyShutdown(new ShutdownEvent(null, false, 1, null));
            Path exported = temporary.getRoot().toPath().resolve("final_penalty_regions" + extension);
            var table = RegionTable.load(exported.toString(), python, "EPSG:2056", network, false);
            var json = PenaltyModelFile.read(PenaltyModelFile.companion(exported.toString()));
            assertEquals(.12, json.cityCenterCoefficient(), 0);
            assertTrue(json.globalFallbacks().get("city").contains("primary"));
            assertEquals(.07, json.regionalCorrections().get("city").get("primary"), 0);
            assertEquals(.03, json.regionalCorrections().get("city").get("secondary"), 0);
            assertEquals(-.02, json.regionalCorrections().get("city").get("residential"), 0);
            assertNull(table.metadata("global", "v2_city_center"));
            assertNull(table.metadata("city", "v2_region_offset"));
            network.getLinks().values().forEach(link -> link.getAttributes().removeAttribute("penalty"));
            cost.setRegionsFile(exported.toString());
            categorizer = new LinkCategorizer(network, config);
            var restored = new FeaturePenaltiesAdapter(network, config, categorizer,
                    new PenaltyKeyManager(config, cost, network, categorizer), () -> null, () -> null, io, 1);
            assertEquals(adapter.computePenalty(center), restored.computePenalty(center), 0);
            assertEquals(adapter.computePenalty(outside), restored.computePenalty(outside), 0);
            for (var link : network.getLinks().values()) assertEquals(adapter.computePenalty(link), restored.computePenalty(link), 0);
            cost.setResetPenaltiesToZeros(true);
            var reset = new FeaturePenaltiesAdapter(network, config, categorizer,
                    new PenaltyKeyManager(config, cost, network, categorizer), () -> null, () -> null, io, 1);
            assertEquals(0, reset.computePenalty(center), 0);
            Path v1 = temporary.getRoot().toPath().resolve("v1" + extension);
            table.write(v1.toString(), (region, road) -> .01, false);
            assertNull(RegionTable.load(v1.toString(), python, "EPSG:2056", network, false).metadata("global", "v2_city_center"));
            cost.setResetPenaltiesToZeros(false);
            cost.setRegionsFile(v1.toString());
            categorizer = new LinkCategorizer(network, config);
            var regionOnly = new FeaturePenaltiesAdapter(network, config, categorizer,
                    new PenaltyKeyManager(config, cost, network, categorizer), () -> null, () -> null, io, 1);
            for (var link : network.getLinks().values()) assertEquals(.1, regionOnly.computePenalty(link), 1e-6);
        }
    }
}
