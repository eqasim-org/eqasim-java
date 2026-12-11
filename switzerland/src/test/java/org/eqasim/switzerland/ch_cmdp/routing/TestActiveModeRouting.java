package org.eqasim.switzerland.ch_cmdp.routing;

import static org.junit.Assert.*;
import org.eqasim.core.components.config.EqasimConfigGroup;
import org.eqasim.switzerland.ch_cmdp.dsim.DsimIntegration;
import org.eqasim.switzerland.ch_cmdp.routing.bike.BikeConfigGroup;
import org.eqasim.switzerland.ch_cmdp.routing.walk.WalkConfigGroup;
import org.eqasim.switzerland.ch_cmdp.runtime.SimulationRuntime;
import org.junit.Test;
import org.matsim.core.config.Config;
import org.matsim.core.config.ConfigUtils;
import org.matsim.core.config.groups.QSimConfigGroup;
import org.matsim.core.scenario.ScenarioUtils;

public class TestActiveModeRouting {
    @Test public void qsimSelectionsKeepRoutingAndSimulationModesConsistent() {
        for (var type : BikeConfigGroup.Type.values()) for (boolean routed : new boolean[] {false, true}) {
            var config = config();
            var bike = ConfigUtils.addOrGetModule(config, BikeConfigGroup.class);
            bike.setType(type); bike.getPrecomputed().setFile("bike.csv"); bike.getPrecomputed().setRouted(routed);
            bike.getTeleportation().setSpeed(5); bike.getTeleportation().setDistanceFactor(1.7);
            ActiveModeRouting.prepareConfig(config);
            boolean network = type == BikeConfigGroup.Type.network || type == BikeConfigGroup.Type.precomputed && routed;
            assertEquals(network, config.routing().getNetworkModes().contains("bike"));
            assertEquals(network, config.qsim().getMainModes().contains("bike"));
            assertEquals(!network, config.routing().getTeleportedModeParams().containsKey("bike"));
            if (network) assertEquals(QSimConfigGroup.LinkDynamics.SeepageQ, config.qsim().getLinkDynamics());
            else assertEquals(5, config.routing().getTeleportedModeParams().get("bike").getTeleportedModeSpeed(), 0);
        }
    }

    @Test public void dsimFileBikesAlwaysTeleportAndExportKeepsTheBaselineChoice() throws Exception {
        for (boolean routed : new boolean[] {false, true}) for (boolean explicitNetworkRequest : new boolean[] {false, true}) {
            var config = config();
            var bike = ConfigUtils.addOrGetModule(config, BikeConfigGroup.class);
            bike.setType(BikeConfigGroup.Type.precomputed); bike.getPrecomputed().setFile("bike.csv"); bike.getPrecomputed().setRouted(routed);
            bike.getTeleportation().setSpeed(5); bike.getTeleportation().setDistanceFactor(1.7);
            var dsim = DsimIntegration.load(explicitNetworkRequest);
            var runtime = new SimulationRuntime(config, dsim, false);
            assertFalse(config.routing().getNetworkModes().contains("bike"));
            assertFalse(config.dsim().getNetworkModes().contains("bike"));
            assertEquals(5, config.routing().getTeleportedModeParams().get("bike").getTeleportedModeSpeed(), 0);
            var scenario = ScenarioUtils.createScenario(config);
            dsim.adaptScenario(scenario); // No vehicle types are required for teleported bikes, even with the old flag.
            var exported = runtime.exportConfig();
            assertEquals("qsim", exported.controller().getMobsim());
            assertEquals(routed, exported.routing().getNetworkModes().contains("bike"));
            var restored = ConfigUtils.addOrGetModule(exported, BikeConfigGroup.class);
            assertTrue(restored.isPrecomputed()); assertEquals(routed, restored.getPrecomputed().isRouted());
            assertEquals("bike.csv", restored.getPrecomputed().getFile());
            assertEquals(5, restored.getTeleportation().getSpeed(), 0);
        }
    }

    @Test public void walkingTeleportationParametersSurviveEngineAdaptation() {
        var config = config();
        var walk = ConfigUtils.addOrGetModule(config, WalkConfigGroup.class);
        walk.setType(WalkConfigGroup.Type.teleportation); walk.getTeleportation().setSpeed(1.8); walk.getTeleportation().setDistanceFactor(1.6);
        config.routing().getOrCreateModeRoutingParams("walk").setPersonSpeedAttribute("customWalkSpeed");
        new SimulationRuntime(config, DsimIntegration.load(false), false);
        assertEquals(1.8, config.routing().getTeleportedModeParams().get("walk").getTeleportedModeSpeed(), 0);
        assertEquals(1.6, config.routing().getTeleportedModeParams().get("walk").getBeelineDistanceFactor(), 0);
        assertEquals("customWalkSpeed", config.routing().getTeleportedModeParams().get("walk").getPersonSpeedAttribute());
    }

    @Test public void invalidSetsAndSelectionsFailEarly() {
        var walk = new WalkConfigGroup();
        assertThrows(IllegalArgumentException.class, () -> walk.getTeleportation().setSpeed(0));
        assertThrows(IllegalArgumentException.class, () -> walk.getMobis().setK(Double.NaN));
        walk.getMobis();
        assertThrows(IllegalArgumentException.class, () -> walk.addParameterSet(new WalkConfigGroup.Mobis()));
        assertThrows(IllegalArgumentException.class, () -> walk.createParameterSet("unknown"));
        var config = config(); ConfigUtils.addOrGetModule(config, BikeConfigGroup.class).setType(BikeConfigGroup.Type.precomputed);
        assertThrows(IllegalArgumentException.class, () -> ActiveModeRouting.prepareConfig(config));
    }

    @Test public void omittedWalkingParameterSetUsesTheModeModulesDefaults() {
        var config = config();
        ConfigUtils.addOrGetModule(config, WalkConfigGroup.class).setType(WalkConfigGroup.Type.teleportation);
        ActiveModeRouting.prepareConfig(config);
        assertEquals(1.3, config.routing().getTeleportedModeParams().get("walk").getTeleportedModeSpeed(), 0);
        assertEquals(1.3, config.routing().getTeleportedModeParams().get("walk").getBeelineDistanceFactor(), 0);
    }

    private static Config config() {
        return ConfigUtils.createConfig(new EqasimConfigGroup(), new WalkConfigGroup(), new BikeConfigGroup());
    }
}
