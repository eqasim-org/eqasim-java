package org.eqasim.core.components.network_calibration.cost_calibration;

import org.eqasim.core.components.network_calibration.NetworkCalibrationConfigGroup;
import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;

public class TestPenaltyManager {
    @Test
    public void testUpdateHasMaximumButNoMinimumStep() {
        NetworkCalibrationConfigGroup config = createConfig();
        PenaltyManager manager = new PenaltyManager(config, config.getCostCalibrationConfigGroup());
        PenaltyGroupKey key = new PenaltyGroupKey(1, true, 0);

        double clippedChange = manager.updatePenalty(key, 1.0, 0.5, 0.1);
        assertEquals(0.1, clippedChange, 1.0e-12);
        assertEquals(0.1, manager.getPenalty(key), 1.0e-12);

        double smallChange = manager.updatePenalty(key, 1.0e-3, 0.1, 0.1);
        assertEquals(1.0e-4, smallChange, 1.0e-12);
        assertEquals(0.1001, manager.getPenalty(key), 1.0e-12);
    }

    @Test
    public void testPenaltyBoundsStillApply() {
        NetworkCalibrationConfigGroup config = createConfig();
        PenaltyManager manager = new PenaltyManager(config, config.getCostCalibrationConfigGroup());
        PenaltyGroupKey key = new PenaltyGroupKey(1, true, 0);

        for (int i = 0; i < 10; i++) {
            manager.updatePenalty(key, 1.0, 0.1, 0.1);
        }
        assertEquals(0.25, manager.getPenalty(key), 1.0e-12);

        for (int i = 0; i < 10; i++) {
            manager.updatePenalty(key, -1.0, 0.1, 0.1);
        }
        assertEquals(0.0, manager.getPenalty(key), 1.0e-12);
    }

    @Test
    public void testAverageOfLastFourPenalties() {
        NetworkCalibrationConfigGroup config = createConfig();
        PenaltyManager manager = new PenaltyManager(config, config.getCostCalibrationConfigGroup());
        PenaltyGroupKey key = new PenaltyGroupKey(1, true, 0);

        for (int i = 0; i < 5; i++) {
            manager.updatePenalty(key, 1.0, 0.5, 0.02);
        }

        assertEquals(0.07, manager.getAverageOfLastFourPenalties(key), 1.0e-12);
    }

    @Test
    public void testActiveCostComponentKeepsInputWhenNotCalibrated() {
        NetworkCalibrationConfigGroup config = createConfig();
        config.setCalibrate("");
        PenaltyManager manager = new PenaltyManager(config, config.getCostCalibrationConfigGroup());
        PenaltyGroupKey key = new PenaltyGroupKey(1, true, 0);
        manager.setPenalty(key, 0.2);

        assertFalse(manager.isCalibrating());
        assertEquals(0.0, manager.updatePenalty(key, 1.0, 0.1, 0.1), 1.0e-12);
        assertEquals(0.2, manager.getPenalty(key), 1.0e-12);
    }

    private static NetworkCalibrationConfigGroup createConfig() {
        NetworkCalibrationConfigGroup config = new NetworkCalibrationConfigGroup();
        config.setActivate(true);
        config.setCalibrate(true);
        CostCalibrationConfigGroup costConfig = config.getCostCalibrationConfigGroup();
        config.setObjective("penalty");
        return config;
    }
}
