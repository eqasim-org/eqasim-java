package org.eqasim.core.components.network_calibration.cost_calibration;

import java.util.List;
import java.util.stream.IntStream;
import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class TestPenaltyUpdateSchedule {
    @Test
    public void defaultsIncreaseIntervalsAtBlockBoundariesAndFinishAt120() {
        var config = new CostCalibrationConfigGroup();
        assertEquals(10, config.getWarmupIterations());
        assertEquals(3, config.getUpdateInterval());
        assertEquals(30, config.getUpdateIntervalIncreasePeriod());
        assertEquals(120, config.getEndIteration());
        assertEquals(List.of(
                10, 13, 16, 19, 22, 25, 28, 31, 34, 37,
                40, 44, 48, 52, 56, 60, 64, 68,
                70, 75, 80, 85, 90, 95,
                100, 106, 112, 118, 120), updates(config, -1, 150));
    }

    @Test
    public void customWarmupAndPeriodAnchorEachBlockAndForceTheFinalUpdate() {
        var config = new CostCalibrationConfigGroup();
        config.setWarmupIterations(7);
        config.setUpdateInterval(2);
        config.setUpdateIntervalIncreasePeriod(10);
        config.setEndIteration(44);
        assertEquals(List.of(7, 9, 11, 13, 15, 17, 20, 23, 26, 27, 31, 35, 37, 42, 44),
                updates(config, 0, 60));
    }

    @Test
    public void zeroIncreasePeriodPreservesAConstantInterval() {
        var config = new CostCalibrationConfigGroup();
        config.setUpdateIntervalIncreasePeriod(0);
        config.setEndIteration(20);
        assertEquals(List.of(10, 13, 16, 19, 20), updates(config, 0, 30));
    }

    @Test
    public void intervalKeepsIncreasingWhenCalibrationIsExtended() {
        var config = new CostCalibrationConfigGroup();
        config.setEndIteration(160);
        assertEquals(List.of(100, 106, 112, 118, 124, 130, 137, 144, 151, 158, 160),
                updates(config, 100, 180));
    }

    @Test
    public void coincidentFirstAndFinalUpdateRunsOnlyOnce() {
        var config = new CostCalibrationConfigGroup();
        config.setWarmupIterations(5);
        config.setEndIteration(5);
        assertTrue(config.shouldUpdateAtIteration(5));
        assertEquals(List.of(5), updates(config, 0, 10));
        config.setUpdateInterval(0);
        assertFalse(config.shouldUpdateAtIteration(5));
    }

    private static List<Integer> updates(CostCalibrationConfigGroup config, int from, int to) {
        return IntStream.rangeClosed(from, to).filter(config::shouldUpdateAtIteration).boxed().toList();
    }
}
