package org.eqasim.core.components.network_calibration.penaltyCalibrationV2;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.apache.commons.math3.linear.Array2DRowRealMatrix;
import org.apache.commons.math3.linear.ArrayRealVector;
import org.apache.commons.math3.linear.CholeskyDecomposition;
import org.eqasim.core.components.network_calibration.RegionTable;
import org.eqasim.core.components.network_calibration.cost_calibration.CostCalibrationConfigGroup;

/**
 * Regularized feedback on station errors, not a gradient of the traffic simulator.
 * The six shared effects and region-by-road offsets are updated jointly without routing.
 */
public final class FeaturePenaltyModel {
    public record Features(int road, int region, double center) { }
    public record Observation(Features features, double error, double weight) { }
    public record Update(boolean rolledBack, double learningRate, double maximumChange) { }
    public record Coefficient(String name, String region, String column) { }

    private final CostCalibrationConfigGroup config;
    private final FeaturePenaltyConfigGroup settings;
    private final List<Coefficient> definitions = new ArrayList<>();
    private final Map<String, Integer> regions = new LinkedHashMap<>();
    private double[] coefficients;
    private double[] prior;
    private double[] best;
    private double bestLoss = Double.POSITIVE_INFINITY;
    private int staleEvaluations;
    private int updates;
    private double gain = 1;

    public FeaturePenaltyModel(Collection<String> regionNames, CostCalibrationConfigGroup config) {
        this.config = config;
        settings = config.getFeatureConfig();
        if (!Double.isFinite(config.getInitialLearningRate()) || config.getInitialLearningRate() < 0
                || !Double.isFinite(config.getMinimumLearningRate()) || config.getMinimumLearningRate() < 0
                || config.getMinimumLearningRate() > config.getInitialLearningRate()
                || !Double.isFinite(config.getMaximumPenaltyUpdate()) || config.getMaximumPenaltyUpdate() <= 0
                || !Double.isFinite(config.getLearningRateDecayScale()) || config.getLearningRateDecayScale() <= 0
                || !Double.isFinite(config.getLearningRateDecayExponent()) || config.getLearningRateDecayExponent() < 0) {
            throw new IllegalArgumentException("V2 requires nonnegative decreasing learning rates, a positive maximumPenaltyUpdate and decay scale, and a nonnegative decay exponent");
        }
        for (String road : RegionTable.ROADS) definitions.add(new Coefficient("road:" + road,
                RegionTable.GLOBAL, "v2_road_" + road));
        definitions.add(new Coefficient("city_center_score/3", RegionTable.GLOBAL, "v2_city_center"));
        regionNames.stream().filter(name -> !RegionTable.GLOBAL.equals(name)).distinct().sorted().forEach(name -> {
            regions.put(name, definitions.size());
            for (String road : RegionTable.ROADS) definitions.add(new Coefficient(
                    "region:" + name + "/road:" + road, name, "v2_region_offset_" + road));
        });
        coefficients = new double[definitions.size()];
        prior = coefficients.clone();
    }

    public Features features(int roadCategory, String region, int centerScore) {
        if (roadCategory < 1 || roadCategory > 5 || centerScore < 0 || centerScore > 3) {
            throw new IllegalArgumentException("Invalid V2 road category or city_center_score");
        }
        Integer regionStart = regions.get(region);
        return new Features(roadCategory - 1, regionStart == null ? -1 : regionStart + roadCategory - 1, centerScore / 3.0);
    }

    public double predict(Features features) {
        return evaluate(coefficients, features);
    }

    private static double evaluate(double[] values, Features features) {
        return values[features.road] + values[5] * features.center
                + (features.region < 0 ? 0 : values[features.region]);
    }

    public List<String> coefficientNames() { return definitions.stream().map(Coefficient::name).toList(); }
    public List<Coefficient> coefficientDefinitions() { return List.copyOf(definitions); }
    public double[] coefficients() { return coefficients.clone(); }

    /** Establishes priors once; fixed-value replay never invokes the feedback update. */
    public void initialize(double[] values) {
        if (values.length != coefficients.length || Arrays.stream(values).anyMatch(v -> !Double.isFinite(v))) {
            throw new IllegalArgumentException("Invalid V2 coefficient vector");
        }
        coefficients = values.clone();
        prior = values.clone();
        // Sparse regional and centrality effects should shrink to the shared road model.
        Arrays.fill(prior, 5, prior.length, 0);
        best = null;
        bestLoss = Double.POSITIVE_INFINITY;
        staleEvaluations = 0;
        updates = 0;
        gain = 1;
    }

    public NormalEquations newFit() { return new NormalEquations(coefficients.length); }

    /** Fits input network/table factors once, before the first iteration. */
    public void initialize(NormalEquations fit) {
        initialize(fit.solve(1e-8, 1e-8, new double[coefficients.length]));
    }

    /**
     * Fits a damped coefficient correction to robust errors. Parameter shrinkage
     * and ridge regularization keep correlated and unobserved effects well posed.
     */
    public Update update(List<Observation> observations, double loss) {
        double regularizedLoss = loss;
        for (int i = 0; i < coefficients.length; i++) {
            double difference = coefficients[i] - prior[i];
            regularizedLoss += 0.5 * regularization(i) * difference * difference;
        }
        if (!Double.isFinite(regularizedLoss)) return new Update(false, 0, 0);
        if (best == null || regularizedLoss < bestLoss - 1e-8) {
            bestLoss = regularizedLoss;
            best = coefficients.clone();
            staleEvaluations = 0;
        } else if (++staleEvaluations >= settings.getNoImprovementPatience()) {
            double change = maximumEffectDifference(coefficients, best);
            coefficients = best.clone();
            gain *= 0.5;
            staleEvaluations = 0;
            return new Update(true, 0, change);
        }

        NormalEquations fit = newFit();
        for (Observation observation : observations) fit.add(observation.features, observation.error, observation.weight);
        if (fit.totalWeight == 0) return new Update(false, 0, 0);
        double[] shrinkageTarget = new double[prior.length];
        for (int i = 0; i < prior.length; i++) shrinkageTarget[i] = prior[i] - coefficients[i];
        double[] direction = fit.solve(settings.getRegularization(), settings.getRegionalRegularization(), shrinkageTarget);
        double decay = Math.pow(1 + updates / config.getLearningRateDecayScale(), config.getLearningRateDecayExponent());
        double rate = gain * (config.getMinimumLearningRate()
                + (config.getInitialLearningRate() - config.getMinimumLearningRate()) / decay);
        double[] proposed = coefficients.clone();
        for (int i = 0; i < proposed.length; i++) proposed[i] += rate * direction[i];
        double maximumChange = maximumEffectDifference(coefficients, proposed);
        double scale = maximumChange > config.getMaximumPenaltyUpdate()
                ? config.getMaximumPenaltyUpdate() / maximumChange : 1;
        for (int i = 0; i < coefficients.length; i++) coefficients[i] += scale * rate * direction[i];
        updates++;
        return new Update(false, rate * scale, maximumChange * scale);
    }

    private double regularization(int index) {
        return index < 6 ? settings.getRegularization() : settings.getRegionalRegularization();
    }

    /** Endpoints bound changes for every possible city-centre score and region. */
    private double maximumEffectDifference(double[] from, double[] to) {
        double maximum = 0;
        for (int road = 0; road < 5; road++) {
            double base = to[road] - from[road];
            double center = to[5] - from[5];
            maximum = Math.max(maximum, Math.max(Math.abs(base), Math.abs(base + center)));
            for (int regionStart : regions.values()) {
                double offset = to[regionStart + road] - from[regionStart + road];
                maximum = Math.max(maximum, Math.max(Math.abs(base + offset), Math.abs(base + center + offset)));
            }
        }
        return maximum;
    }

    /** Sparse rows touch at most three entries; the small dense system is solved only at updates. */
    public static final class NormalEquations {
        private final double[][] matrix;
        private final double[] rhs;
        private double totalWeight;

        private NormalEquations(int size) {
            matrix = new double[size][size];
            rhs = new double[size];
        }

        public void add(Features features, double target, double weight) {
            if (!Double.isFinite(target) || !Double.isFinite(weight) || weight <= 0) return;
            for (int i = 0; i < 3; i++) {
                int row = index(features, i);
                if (row < 0) continue;
                double rowValue = i == 1 ? features.center : 1;
                rhs[row] += weight * rowValue * target;
                for (int j = 0; j < 3; j++) {
                    int column = index(features, j);
                    double columnValue = j == 1 ? features.center : 1;
                    if (column >= 0) matrix[row][column] += weight * rowValue * columnValue;
                }
            }
            totalWeight += weight;
        }

        private static int index(Features features, int position) {
            return position == 0 ? features.road : position == 1 ? 5 : features.region;
        }

        private double[] solve(double sharedRidge, double regionalRidge, double[] target) {
            if (totalWeight == 0) return target.clone();
            double[][] system = new double[rhs.length][rhs.length];
            double[] response = new double[rhs.length];
            for (int i = 0; i < rhs.length; i++) {
                double ridge = i < 6 ? sharedRidge : regionalRidge;
                for (int j = 0; j < rhs.length; j++) system[i][j] = matrix[i][j] / totalWeight;
                system[i][i] += ridge;
                response[i] = rhs[i] / totalWeight + ridge * target[i];
            }
            return new CholeskyDecomposition(new Array2DRowRealMatrix(system, false), 1e-10, 1e-12)
                    .getSolver().solve(new ArrayRealVector(response, false)).toArray();
        }
    }
}
