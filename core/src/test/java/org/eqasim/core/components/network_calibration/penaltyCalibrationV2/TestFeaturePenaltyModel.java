package org.eqasim.core.components.network_calibration.penaltyCalibrationV2;

import java.util.ArrayList;
import java.util.List;
import org.eqasim.core.components.network_calibration.cost_calibration.CostCalibrationConfigGroup;
import org.junit.Test;
import static org.junit.Assert.*;

public class TestFeaturePenaltyModel {
    @Test public void oppositeStationErrorsCanSeparateCenterAndRoadEffects() {
        var config = new CostCalibrationConfigGroup();
        var model = new FeaturePenaltyModel(List.of("global", "city"), config);
        double[] initial = model.coefficients(); initial[1] = .1;
        model.initialize(initial);
        var outside = model.features(2, "global", 0);
        var center = model.features(2, "global", 3);
        var update = model.update(List.of(new FeaturePenaltyModel.Observation(outside, -.3, 1),
                new FeaturePenaltyModel.Observation(center, .3, 1)), 1);
        assertTrue(model.predict(outside) < .1);
        assertTrue(model.predict(center) > .1);
        assertEquals(0, model.coefficients()[6], 1e-12);
        assertTrue(update.maximumChange() <= config.getMaximumPenaltyUpdate() + 1e-12);
    }

    @Test public void initializationProjectsInputFactorsAndInterpolatesOrdinalCentrality() {
        var model = new FeaturePenaltyModel(List.of("global", "city"), new CostCalibrationConfigGroup());
        var fit = model.newFit();
        fit.add(model.features(2, "global", 0), .1, 1);
        fit.add(model.features(2, "global", 3), .16, 1);
        fit.add(model.features(2, "city", 0), .13, 1);
        model.initialize(fit);
        assertEquals(.14, model.predict(model.features(2, "global", 2)), 1e-7);
        assertEquals(.19, model.predict(model.features(2, "city", 3)), 1e-7);
    }

    @Test public void collinearFeaturesRemainFiniteAndLargeFeedbackIsStepLimited() {
        var config = new CostCalibrationConfigGroup();
        var model = new FeaturePenaltyModel(List.of("global", "city", "unobserved"), config);
        var features = model.features(1, "city", 3);
        var result = model.update(List.of(new FeaturePenaltyModel.Observation(features, 1, 1)), 1);
        assertTrue(result.maximumChange() <= config.getMaximumPenaltyUpdate() + 1e-12);
        for (double coefficient : model.coefficients()) assertTrue(Double.isFinite(coefficient));
        assertEquals(0, model.coefficients()[model.features(1, "unobserved", 0).region()], 0);
    }

    @Test public void cityCenterEffectIsSharedWhileRegionalCorrectionsDependOnTheRoad() {
        var model = new FeaturePenaltyModel(List.of("global", "city", "other"), new CostCalibrationConfigGroup());
        double[] values = model.coefficients();
        assertEquals(6 + 5 * 2, values.length);
        values[1] = .1; values[2] = .15; values[5] = .12;
        values[model.features(2, "city", 0).region()] = .05;
        values[model.features(3, "city", 0).region()] = -.02;
        model.initialize(values);
        for (String region : List.of("global", "city", "other")) for (int road = 1; road <= 5; road++) {
            double outside = model.predict(model.features(road, region, 0));
            assertEquals(.12, model.predict(model.features(road, region, 3)) - outside, 1e-12);
            assertEquals(.04, model.predict(model.features(road, region, 1)) - outside, 1e-12);
        }
        assertEquals(.15, model.predict(model.features(2, "city", 0)), 1e-12);
        assertEquals(.13, model.predict(model.features(3, "city", 0)), 1e-12);
        assertEquals(.1, model.predict(model.features(2, "other", 0)), 1e-12);
        assertTrue(model.coefficientNames().contains("region:city/road:primary"));
        assertTrue(model.coefficientNames().contains("region:city/road:secondary"));
    }

    @Test public void conflictingRoadErrorsProduceOpposingLocalCorrections() {
        var config = new CostCalibrationConfigGroup();
        var model = new FeaturePenaltyModel(List.of("global", "city", "other"), config);
        double[] values = model.coefficients(); values[1] = .1; values[2] = .1;
        model.initialize(values);
        var result = model.update(List.of(
                new FeaturePenaltyModel.Observation(model.features(2, "city", 0), .4, 1),
                new FeaturePenaltyModel.Observation(model.features(3, "city", 0), -.4, 1),
                new FeaturePenaltyModel.Observation(model.features(2, "global", 0), 0, 1),
                new FeaturePenaltyModel.Observation(model.features(3, "global", 0), 0, 1)), 1);
        assertTrue(model.coefficients()[model.features(2, "city", 0).region()] > 0);
        assertTrue(model.coefficients()[model.features(3, "city", 0).region()] < 0);
        assertEquals(0, model.coefficients()[model.features(2, "other", 0).region()], 0);
        assertEquals(0, model.coefficients()[model.features(4, "city", 0).region()], 0);
        assertTrue(result.maximumChange() <= config.getMaximumPenaltyUpdate() + 1e-12);
        for (int road = 1; road <= 5; road++) for (String region : List.of("global", "city", "other")) {
            double initialFactor = values[road - 1];
            for (int score = 0; score <= 3; score++) assertTrue(
                    Math.abs(model.predict(model.features(road, region, score)) - initialFactor)
                            <= config.getMaximumPenaltyUpdate() + 1e-12);
        }
    }

    @Test public void sustainedDeteriorationRestoresEvaluatedCoefficientsAndReducesGain() {
        var config = new CostCalibrationConfigGroup();
        var model = new FeaturePenaltyModel(List.of("global"), config);
        var features = model.features(2, "global", 0);
        var observations = List.of(new FeaturePenaltyModel.Observation(features, .1, 1));
        double firstRate = model.update(observations, 1).learningRate();
        model.update(observations, 2);
        model.update(observations, 2);
        assertTrue(model.update(observations, 2).rolledBack());
        assertEquals(0, model.predict(features), 0);
        assertTrue(model.update(observations, 1).learningRate() < firstRate);
    }

    @Test public void feedbackConvergesOnASyntheticMonotoneResponseWithoutSensitivityRuns() {
        var config = new CostCalibrationConfigGroup();
        var model = new FeaturePenaltyModel(List.of("global", "city"), config);
        double initialLoss = 0, finalLoss = 0;
        for (int iteration = 0; iteration < 120; iteration++) {
            var observations = new ArrayList<FeaturePenaltyModel.Observation>();
            double loss = 0;
            for (String region : List.of("global", "city")) for (int road : List.of(1, 2)) for (int center : List.of(0, 3)) {
                var features = model.features(road, region, center);
                double target = (road == 1 ? .08 : .12) + .06 * center / 3.0
                        + (region.equals("city") ? (road == 1 ? .02 : -.02) : 0);
                // A normal iteration responds to the current penalty; no perturbed evaluations.
                double residual = 8 * (target - model.predict(features));
                loss += Math.log(Math.cosh(residual));
                observations.add(new FeaturePenaltyModel.Observation(features, Math.tanh(residual), 1));
            }
            if (iteration == 0) initialLoss = loss;
            finalLoss = loss;
            model.update(observations, loss / observations.size());
        }
        assertTrue("Initial loss=" + initialLoss + ", final loss=" + finalLoss, finalLoss < initialLoss * .05);
    }
}
