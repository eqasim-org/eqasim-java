package org.eqasim.switzerland.ch_cmdp.routing;

import static org.junit.Assert.*;

import java.nio.file.Path;
import org.eqasim.core.scenario.cutter.CutterConfigLoader;
import org.eqasim.core.simulation.EqasimConfigurator;
import org.eqasim.switzerland.ch_cmdp.SwitzerlandConfigurator;
import org.eqasim.switzerland.ch_cmdp.routing.bike.BikeConfigGroup;
import org.eqasim.switzerland.ch_cmdp.routing.walk.WalkConfigGroup;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.matsim.core.config.CommandLine;
import org.matsim.core.config.Config;
import org.matsim.core.config.ConfigGroup;
import org.matsim.core.config.ConfigUtils;
import org.matsim.core.config.ConfigWriter;

public class TestCutterConfigReload {
    @Rule public TemporaryFolder temporary = new TemporaryFolder();

    @Test public void reloadPreservesFileValuesAndKeepsTheScenarioIndependent() throws Exception {
        Config input = ConfigUtils.createConfig(new WalkConfigGroup(), new BikeConfigGroup());
        var walk = ConfigUtils.addOrGetModule(input, WalkConfigGroup.class);
        walk.setType(WalkConfigGroup.Type.precomputed);
        walk.getMobis().setV0MetersPerSecond(1.91);
        walk.getMobis().setK(4.21);
        walk.getMobis().setUphillPenalty(1.17);
        walk.getMobis().setFlatGrade(.07);
        walk.getMobis().setDetourFactor(1.67);
        walk.getPrecomputed().setFile("custom-walk.csv.gz");
        walk.getTeleportation().setSpeed(2.2);
        walk.getTeleportation().setDistanceFactor(1.8);
        var bike = ConfigUtils.addOrGetModule(input, BikeConfigGroup.class);
        bike.setType(BikeConfigGroup.Type.precomputed);
        bike.getPrecomputed().setFile("custom-bike.csv.zst");
        bike.getPrecomputed().setRouted(true);
        bike.getTeleportation().setSpeed(8.8);
        bike.getTeleportation().setDistanceFactor(1.9);
        Path path = temporary.newFile("config.xml").toPath();
        new ConfigWriter(input).write(path.toString());
        var command = command(path);

        // Reproduce the cutter's initial load before its independent, late reload.
        var configurator = EqasimConfigurator.getInstance(command);
        var scenarioConfig = ConfigUtils.loadConfig(path.toString());
        configurator.updateConfig(scenarioConfig);
        for (int i = 0; i < 3; i++) {
            var reloaded = CutterConfigLoader.load(command);
            var actualWalk = ConfigUtils.addOrGetModule(reloaded, WalkConfigGroup.class);
            var actualBike = ConfigUtils.addOrGetModule(reloaded, BikeConfigGroup.class);
            assertGroupValues(walk, actualWalk);
            assertGroupValues(bike, actualBike);
            assertNotSame(scenarioConfig.getModules().get(WalkConfigGroup.GROUP_NAME), actualWalk);
            assertNotSame(scenarioConfig.getModules().get(BikeConfigGroup.GROUP_NAME), actualBike);
            assertEquals(1, actualWalk.getParameterSets("mobis").size());
            actualWalk.getMobis().setK(99);
            assertEquals(4.21, ConfigUtils.addOrGetModule(scenarioConfig, WalkConfigGroup.class).getK(), 0);
        }
        // Updating an already typed config remains a no-op and preserves its values.
        configurator.updateConfig(scenarioConfig);
        assertGroupValues(walk, scenarioConfig.getModules().get(WalkConfigGroup.GROUP_NAME));
    }

    @Test public void reloadMigratesLegacyWalkingValuesWithoutReplacingThemWithDefaults() throws Exception {
        var config = ConfigUtils.createConfig();
        var walking = new ConfigGroup(WalkConfigGroup.GROUP_NAME);
        walking.addParam("model", "mobis");
        walking.addParam("v0_m_s", "1.87");
        walking.addParam("k", "6.3");
        config.addModule(walking);
        Path path = temporary.newFile("legacy.xml").toPath();
        new ConfigWriter(config).write(path.toString());
        var command = command(path);
        for (int i = 0; i < 2; i++) {
            var loaded = CutterConfigLoader.load(command);
            var actual = ConfigUtils.addOrGetModule(loaded, WalkConfigGroup.class);
            assertEquals(1.87, actual.getV0MetersPerSecond(), 0);
            assertEquals(6.3, actual.getK(), 0);
            assertEquals(new WalkConfigGroup().getFlatGrade(), actual.getFlatGrade(), 0);
            assertEquals(1, actual.getParameterSets("mobis").size());
            assertFalse(loaded.getModules().containsKey(BikeConfigGroup.GROUP_NAME));
        }
    }

    @Test public void genuineDuplicateParameterSetsStillFail() throws Exception {
        var config = ConfigUtils.createConfig();
        var walk = new ConfigGroup(WalkConfigGroup.GROUP_NAME);
        walk.addParam("type", "mobis");
        var first = new ConfigGroup("mobis"); first.addParam("k", "2");
        var second = new ConfigGroup("mobis"); second.addParam("k", "3");
        walk.addParameterSet(first);
        walk.addParameterSet(second);
        config.addModule(walk);
        Path path = temporary.newFile("duplicate.xml").toPath();
        new ConfigWriter(config).write(path.toString());
        var command = command(path);
        var error = assertThrows(IllegalArgumentException.class, () -> CutterConfigLoader.load(command));
        assertTrue(error.getMessage().contains("Duplicate mobis"));
    }

    private static CommandLine command(Path path) throws Exception {
        return new CommandLine.Builder(new String[] {"--config-path", path.toString(),
                "--eqasim-configurator", SwitzerlandConfigurator.class.getName()})
                .allowOptions("config-path", "eqasim-configurator").build();
    }

    private static void assertGroupValues(ConfigGroup expected, ConfigGroup actual) {
        assertEquals(expected.getClass(), actual.getClass());
        assertEquals(expected.getParams(), actual.getParams());
        assertEquals(expected.getParameterSets().keySet(), actual.getParameterSets().keySet());
        for (var entry : expected.getParameterSets().entrySet()) {
            var expectedSets = entry.getValue().iterator();
            var actualSets = actual.getParameterSets(entry.getKey()).iterator();
            while (expectedSets.hasNext()) assertGroupValues(expectedSets.next(), actualSets.next());
            assertFalse(actualSets.hasNext());
        }
    }
}
