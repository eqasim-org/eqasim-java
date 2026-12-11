package org.eqasim.switzerland.ch_cmdp.scenario;

import static org.junit.Assert.*;
import org.eqasim.core.components.config.EqasimConfigGroup;
import org.eqasim.switzerland.ch_cmdp.mode_choice.SwissModeChoiceModule;
import org.eqasim.switzerland.ch_cmdp.routing.walk.*;
import org.eqasim.switzerland.ch_cmdp.routing.bike.BikeConfigGroup;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.matsim.contribs.discrete_mode_choice.modules.config.DiscreteModeChoiceConfigGroup;
import org.matsim.core.config.*;

public class TestAdaptWalkingConfig {
    @Rule public TemporaryFolder temporary = new TemporaryFolder();

    @Test public void omittedOptionsPreserveExistingModelAndParameters() throws Exception {
        var config = ConfigUtils.createConfig(new EqasimConfigGroup(), new DiscreteModeChoiceConfigGroup(), new WalkConfigGroup());
        var walking = ConfigUtils.addOrGetModule(config, WalkConfigGroup.class);
        walking.setModel("teleportation"); walking.setK(4);
        var preserved = ConfigUtils.addOrGetModule(adapt(config), WalkConfigGroup.class);
        assertEquals("teleportation", preserved.getModel()); assertEquals(4, preserved.getK(), 0);
        var switched = ConfigUtils.addOrGetModule(adapt(config, "--walk-model", "mobis"), WalkConfigGroup.class);
        assertEquals("mobis", switched.getModel()); assertEquals(4, switched.getK(), 0);
        // A later invocation with a fresh config must not inherit static options from a previous call.
        var fresh = ConfigUtils.addOrGetModule(adapt(ConfigUtils.createConfig(new EqasimConfigGroup(), new DiscreteModeChoiceConfigGroup())), WalkConfigGroup.class);
        assertEquals("mobis", fresh.getModel()); assertEquals(MobisWalkTravelTime.DEFAULT_K, fresh.getK(), 0);
    }

    @Test public void mainWritesWalkingOverridesAfterNormalAdaptation() throws Exception {
        var adapted = adapt(ConfigUtils.createConfig(new EqasimConfigGroup(), new DiscreteModeChoiceConfigGroup()),
                "--walk-model", "mobis", "--walk-v0_m_s", "2", "--walk-k", "1.1",
                "--walk-uphill_penalty", "0.4", "--walk-flat_grade", "0.01", "--walk-detour_factor", "1.2");
        var walking = ConfigUtils.addOrGetModule(adapted, WalkConfigGroup.class);
        assertEquals("mobis", walking.getModel());
        assertEquals(2, walking.getV0MetersPerSecond(), 0); assertEquals(1.1, walking.getK(), 0);
        assertEquals(.4, walking.getUphillPenalty(), 0); assertEquals(.01, walking.getFlatGrade(), 0);
        assertEquals(1.2, walking.getDetourFactor(), 0);
        // Existing adaptations retain their own settings: MOBIS coefficients live only in swissWalking.
        assertEquals(1.3, adapted.routing().getOrCreateModeRoutingParams("walk").getTeleportedModeSpeed(), 0);
        assertEquals(1.3, adapted.routing().getOrCreateModeRoutingParams("walk").getBeelineDistanceFactor(), 0);
    }

    @Test public void airportConstraintAndActivityAreIncludedInWrittenConfig() throws Exception {
        var adapted = adapt(ConfigUtils.createConfig(new EqasimConfigGroup(), new DiscreteModeChoiceConfigGroup()));
        var dmc = ConfigUtils.addOrGetModule(adapted, DiscreteModeChoiceConfigGroup.class);
        assertTrue(dmc.getTripConstraints().contains(SwissModeChoiceModule.AIRPORT_CONSTRAINT_NAME));
        assertTrue(dmc.getTripConstraints().contains(SwissModeChoiceModule.BORDER_CONSTRAINT_NAME));
        var activity = adapted.scoring().getActivityParams("airport");
        assertNotNull(activity);
        assertFalse(activity.isScoringThisActivityAtAll());
        assertTrue(adapted.replanning().getStrategySettings().stream()
                .anyMatch(strategy -> "ReRoute".equals(strategy.getStrategyName())
                        && strategy.getSubpopulation() == null && strategy.getWeight() > 0));
    }

    @Test public void fileOptionsAndNestedParametersSurviveAdaptationAndReload() throws Exception {
        var adapted = adapt(ConfigUtils.createConfig(new EqasimConfigGroup(), new DiscreteModeChoiceConfigGroup()),
                "--walk-file", "routes/walk.csv.gz", "--bike-file", "routes/bike.csv.gz", "--bike-routed", "true",
                "--walk-speed_m_s", "1.7", "--bike-speed_m_s", "5", "--bike-distance-factor", "1.6");
        var walk = ConfigUtils.addOrGetModule(adapted, WalkConfigGroup.class);
        var bike = ConfigUtils.addOrGetModule(adapted, BikeConfigGroup.class);
        assertTrue(walk.isPrecomputed()); assertEquals("routes/walk.csv.gz", walk.getPrecomputed().getFile());
        assertTrue(bike.isPrecomputed()); assertTrue(bike.getPrecomputed().isRouted());
        assertTrue(adapted.routing().getNetworkModes().contains("bike"));
        assertEquals(5, bike.getTeleportation().getSpeed(), 0);
        var reloaded = adapt(adapted);
        assertTrue(ConfigUtils.addOrGetModule(reloaded, BikeConfigGroup.class).getPrecomputed().isRouted());
        assertEquals(1.7, ConfigUtils.addOrGetModule(reloaded, WalkConfigGroup.class).getTeleportation().getSpeed(), 0);
        var teleported = adapt(adapted, "--bike-type", "teleportation");
        assertFalse(teleported.routing().getNetworkModes().contains("bike"));
        assertFalse(teleported.qsim().getMainModes().contains("bike"));
        assertEquals(5, teleported.routing().getTeleportedModeParams().get("bike").getTeleportedModeSpeed(), 0);
        assertEquals(1.6, teleported.routing().getTeleportedModeParams().get("bike").getBeelineDistanceFactor(), 0);
    }

    @Test public void legacyFlatWalkingConfigIsWrittenAsNestedSets() throws Exception {
        var file = temporary.newFile("legacy.xml");
        java.nio.file.Files.writeString(file.toPath(), """
                <?xml version="1.0" ?>
                <!DOCTYPE config SYSTEM "http://www.matsim.org/files/dtd/config_v2.dtd">
                <config><module name="swissWalking"><param name="model" value="mobis" />
                <param name="k" value="4" /></module></config>
                """);
        var loaded = ConfigUtils.loadConfig(file.toString(), new WalkConfigGroup());
        assertEquals(4, ConfigUtils.addOrGetModule(loaded, WalkConfigGroup.class).getMobis().getK(), 0);
        var output = temporary.newFile("nested.xml"); ConfigUtils.writeConfig(loaded, output.toString());
        var text = java.nio.file.Files.readString(output.toPath());
        assertTrue(text.contains("<parameterset type=\"mobis\""));
        assertFalse(ConfigUtils.addOrGetModule(loaded, WalkConfigGroup.class).getParams().containsKey("model"));
    }

    @Test public void movingOutputConfigPreservesExistingRelativeFileLocations() throws Exception {
        var source = temporary.newFolder("source").toPath(); var target = temporary.newFolder("target").toPath();
        var config = ConfigUtils.createConfig(new EqasimConfigGroup(), new DiscreteModeChoiceConfigGroup(), new WalkConfigGroup());
        var walk = ConfigUtils.addOrGetModule(config, WalkConfigGroup.class);
        walk.setType(WalkConfigGroup.Type.precomputed); walk.getPrecomputed().setFile("walk.csv");
        var data = source.resolve("walk.csv"); java.nio.file.Files.writeString(data, "header\n");
        ConfigUtils.writeConfig(config, source.resolve("config.xml").toString());
        RunAdaptConfig.main(new String[] {"--input-path", source.resolve("config.xml").toString(),
                "--output-path", target.resolve("config.xml").toString(), "--downsamplingRate", "1",
                "--replanningRate", "0.05", "--prefix", "test_"});
        var reloaded = ConfigUtils.loadConfig(target.resolve("config.xml").toString(), new WalkConfigGroup());
        var file = ConfigUtils.addOrGetModule(reloaded, WalkConfigGroup.class).getPrecomputed().getFile();
        assertEquals(data.toAbsolutePath().normalize(), java.nio.file.Path.of(
                ConfigGroup.getInputFileURL(reloaded.getContext(), file).toURI()).normalize());
    }

    private Config adapt(Config original, String... options) throws Exception {
        var folder = temporary.newFolder();
        var input = new java.io.File(folder, "input.xml"); var output = new java.io.File(folder, "output.xml");
        ConfigUtils.writeConfig(original, input.toString());
        var args = new java.util.ArrayList<>(java.util.List.of("--input-path", input.toString(), "--output-path", output.toString(),
                "--downsamplingRate", "1", "--replanningRate", "0.05", "--prefix", "test_"));
        args.addAll(java.util.List.of(options));
        String prefix = SwissConfigAdapter.prefix;
        double sampling = SwissConfigAdapter.downsamplingRate, replanning = SwissConfigAdapter.replanningRate;
        try {
            RunAdaptConfig.main(args.toArray(String[]::new));
        } finally {
            SwissConfigAdapter.prefix = prefix;
            SwissConfigAdapter.downsamplingRate = sampling; SwissConfigAdapter.replanningRate = replanning;
        }
        return ConfigUtils.loadConfig(output.toString(), new WalkConfigGroup());
    }
}
