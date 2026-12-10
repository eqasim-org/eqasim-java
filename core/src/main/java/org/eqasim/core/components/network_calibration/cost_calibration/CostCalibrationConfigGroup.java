package org.eqasim.core.components.network_calibration.cost_calibration;

import org.matsim.core.config.Config;
import org.matsim.core.config.ConfigGroup;
import org.matsim.core.config.ReflectiveConfigGroup;

import java.net.URL;
import java.util.Map;
import org.eqasim.core.components.network_calibration.penaltyCalibrationV2.FeaturePenaltyConfigGroup;

public class CostCalibrationConfigGroup extends ReflectiveConfigGroup {
    public static final String GROUP_NAME = "costCalibration";

    private static final String UPDATE_INTERVAL = "updateInterval";
    private static final String UPDATE_INTERVAL_INCREASE_PERIOD = "updateIntervalIncreasePeriod";
    private static final String WARMUP_ITERATIONS = "warmupIterations";
    private static final String END_ITERATION = "endIteration";
    private static final String RAMP_FACTOR = "rampFactor";
    private static final String TRUNK_FACTOR = "trunkFactor";
    private static final String INITIAL_LEARNING_RATE = "initialLearningRate";
    private static final String MINIMUM_LEARNING_RATE = "minimumLearningRate";
    private static final String LEARNING_RATE_DECAY_SCALE = "learningRateDecayScale";
    private static final String LEARNING_RATE_DECAY_EXPONENT = "learningRateDecayExponent";
    private static final String MAXIMUM_PENALTY_UPDATE = "maximumPenaltyUpdate";
    private static final String ROBUST_ERROR_THRESHOLD = "robustErrorThreshold";
    private static final String ROBUST_ERROR_EPSILON = "robustErrorEpsilon";
    private static final String SAMPLE_SIZE_SHRINKAGE = "sampleSizeShrinkage";
    private static final String SIGN_REVERSAL_FACTOR = "signReversalFactor";
    private static final String SIGN_REVERSAL_THRESHOLD = "signReversalThreshold";
    private static final String MINIMUM_GAIN_MULTIPLIER = "minimumGainMultiplier";
    private static final String GAIN_RECOVERY_RATE = "gainRecoveryRate";
    private static final String MIN_OBSERVATIONS_SPECIAL_REGION = "minObservationsSpecialRegion";
    private static final String RESET_PENALTIES_TO_ZEROS = "resetPenaltiesToZeros";

    private int updateInterval = 3;
    private String version = "v1";
    private int updateIntervalIncreasePeriod = 30;
    private int warmupIterations = 10;
    private int endIteration = 120;
    private double rampFactor = 1.1;
    private double trunkFactor = 1.25;
    private double initialLearningRate = 0.2;
    private double minimumLearningRate = 0.08;
    private double learningRateDecayScale = 6.0;
    private double learningRateDecayExponent = 0.8;
    private double maximumPenaltyUpdate = 0.075;
    private double robustErrorThreshold = 0.25;
    private double robustErrorEpsilon = 2.0;
    private double sampleSizeShrinkage = 7.0;
    private double signReversalFactor = 0.7;
    private double signReversalThreshold = 0.003;
    private double minimumGainMultiplier = 0.1;
    private double gainRecoveryRate = 0.25;
    private int minObservationsSpecialRegion = 4;
    private boolean resetPenaltiesToZeros = false;

    public CostCalibrationConfigGroup() {
        super(GROUP_NAME);
    }

    @StringGetter("version") public String getVersion() { return version; }
    @StringSetter("version") public void setVersion(String value) {
        if (!"v1".equals(value) && !"v2".equals(value)) {
            throw new IllegalArgumentException("costCalibration.version must be v1 or v2: " + value);
        }
        version = value;
    }

    @Override
    public ConfigGroup createParameterSet(String type) {
        if (FeaturePenaltyConfigGroup.GROUP_NAME.equals(type)) return new FeaturePenaltyConfigGroup();
        throw new IllegalArgumentException("Unknown costCalibration parameter set: " + type);
    }

    public FeaturePenaltyConfigGroup getFeatureConfig() {
        var existing = getParameterSets(FeaturePenaltyConfigGroup.GROUP_NAME);
        if (!existing.isEmpty()) return (FeaturePenaltyConfigGroup) existing.iterator().next();
        var settings = new FeaturePenaltyConfigGroup();
        addParameterSet(settings);
        return settings;
    }


    private String regionsFile = "";
    private String regionIoPython = "python";
    private org.eqasim.core.components.network_calibration.RegionTable regions = new org.eqasim.core.components.network_calibration.RegionTable();
    @StringGetter("regionsFile") public String getRegionsFile() { return regionsFile; }
    @StringSetter("regionsFile") public void setRegionsFile(String value) { regionsFile = value; }
    @StringGetter("regionIoPython") public String getRegionIoPython() { return regionIoPython; }
    @StringSetter("regionIoPython") public void setRegionIoPython(String value) { regionIoPython = value; }
    public org.eqasim.core.components.network_calibration.RegionTable getRegions() { return regions; }
    public void loadRegions(org.matsim.api.core.v01.network.Network network, String crs) {
        regions = org.eqasim.core.components.network_calibration.RegionTable.load(regionsFile, regionIoPython, crs, network, false);
    }

    @Override
    public Map<String, String> getComments() {
        Map<String, String> comments = super.getComments();
        comments.put("version", "Penalty implementation: v1 independent group factors (default), or v2 shared road, city-centre and regional effects");
        comments.put(UPDATE_INTERVAL, "Initial interval between penalty updates (default: 3)");
        comments.put(UPDATE_INTERVAL_INCREASE_PERIOD, "Iterations per schedule block, starting at warmupIterations. Each block increases the update interval by one and starts with an update; zero keeps a constant interval (default: 30)");
        comments.put(WARMUP_ITERATIONS, "Iterations before the first penalty update (default: 10)");
        comments.put(END_ITERATION, "Last penalty-update iteration, always updated even when outside the regular schedule (default: 120)");

        comments.put(RAMP_FACTOR, "Multiplier applied to penalties on ramp links (default: 1.0)");
        comments.put(TRUNK_FACTOR, "Multiplier applied to penalties on trunk links (default: 1.0)");
        comments.put(INITIAL_LEARNING_RATE, "Initial penalty-controller learning rate (default: 0.25)");
        comments.put(MINIMUM_LEARNING_RATE, "Asymptotic minimum learning rate (default: 0.07)");
        comments.put(LEARNING_RATE_DECAY_SCALE, "Scale of the learning-rate decay schedule (default: 6.0)");
        comments.put(LEARNING_RATE_DECAY_EXPONENT, "Exponent of the learning-rate decay schedule (default: 0.8)");
        comments.put(MAXIMUM_PENALTY_UPDATE, "Maximum absolute penalty change per update (default: 0.10)");
        comments.put(ROBUST_ERROR_THRESHOLD, "Transition threshold of the robust flow-error function (default: 0.20)");
        comments.put(ROBUST_ERROR_EPSILON, "Flow denominator stabilizer in veh/h/lane (default: 2.0)");
        comments.put(SAMPLE_SIZE_SHRINKAGE, "Robust-error shrinkage strength (default: 8.0)");
        comments.put(SIGN_REVERSAL_FACTOR, "Gain multiplier applied after an error sign reversal (default: 0.60)");
        comments.put(SIGN_REVERSAL_THRESHOLD, "Minimum error magnitude counted as a sign reversal (default: 0.03)");
        comments.put(MINIMUM_GAIN_MULTIPLIER, "Lower bound for group-specific controller gain (default: 0.15)");
        comments.put(GAIN_RECOVERY_RATE, "Fraction of lost controller gain recovered per update (default: 0.10)");

        comments.put(MIN_OBSERVATIONS_SPECIAL_REGION, "Minimum observations before keeping a special-region group separate (default: 4)");
        comments.put(RESET_PENALTIES_TO_ZEROS, "Whether to reset penalties to zeros when simulation starts (default: false)");
        return comments;
    }

    @StringGetter(UPDATE_INTERVAL) public int getUpdateInterval() { return updateInterval; }
    @StringSetter(UPDATE_INTERVAL) public void setUpdateInterval(int value) { updateInterval = value; }
    @StringGetter(UPDATE_INTERVAL_INCREASE_PERIOD) public int getUpdateIntervalIncreasePeriod() { return updateIntervalIncreasePeriod; }
    @StringSetter(UPDATE_INTERVAL_INCREASE_PERIOD) public void setUpdateIntervalIncreasePeriod(int value) { updateIntervalIncreasePeriod = value; }
    @StringGetter(WARMUP_ITERATIONS) public int getWarmupIterations() { return warmupIterations; }
    @StringSetter(WARMUP_ITERATIONS) public void setWarmupIterations(int value) { warmupIterations = value; }
    @StringGetter(END_ITERATION) public int getEndIteration() { return endIteration; }
    @StringSetter(END_ITERATION) public void setEndIteration(int value) { endIteration = value; }

    /** Each schedule block starts at warmup + n * period and uses interval + n. */
    public boolean shouldUpdateAtIteration(int iteration) {
        if (updateInterval <= 0 || iteration < warmupIterations || iteration > endIteration) {
            return false;
        }
        if (iteration == endIteration) {
            return true;
        }
        long elapsed = (long) iteration - warmupIterations;
        long block = updateIntervalIncreasePeriod > 0 ? elapsed / updateIntervalIncreasePeriod : 0;
        long offset = updateIntervalIncreasePeriod > 0 ? elapsed % updateIntervalIncreasePeriod : elapsed;
        return offset % ((long) updateInterval + block) == 0;
    }
    @StringGetter(RAMP_FACTOR) public double getRampFactor() { return rampFactor; }
    @StringSetter(RAMP_FACTOR) public void setRampFactor(double value) { rampFactor = value; }
    @StringGetter(TRUNK_FACTOR) public double getTrunkFactor() { return trunkFactor; }
    @StringSetter(TRUNK_FACTOR) public void setTrunkFactor(double value) { trunkFactor = value; }
    @StringGetter(INITIAL_LEARNING_RATE) public double getInitialLearningRate() { return initialLearningRate; }
    @StringSetter(INITIAL_LEARNING_RATE) public void setInitialLearningRate(double value) { initialLearningRate = value; }
    @StringGetter(MINIMUM_LEARNING_RATE) public double getMinimumLearningRate() { return minimumLearningRate; }
    @StringSetter(MINIMUM_LEARNING_RATE) public void setMinimumLearningRate(double value) { minimumLearningRate = value; }
    @StringGetter(LEARNING_RATE_DECAY_SCALE) public double getLearningRateDecayScale() { return learningRateDecayScale; }
    @StringSetter(LEARNING_RATE_DECAY_SCALE) public void setLearningRateDecayScale(double value) { learningRateDecayScale = value; }
    @StringGetter(LEARNING_RATE_DECAY_EXPONENT) public double getLearningRateDecayExponent() { return learningRateDecayExponent; }
    @StringSetter(LEARNING_RATE_DECAY_EXPONENT) public void setLearningRateDecayExponent(double value) { learningRateDecayExponent = value; }
    @StringGetter(MAXIMUM_PENALTY_UPDATE) public double getMaximumPenaltyUpdate() { return maximumPenaltyUpdate; }
    @StringSetter(MAXIMUM_PENALTY_UPDATE) public void setMaximumPenaltyUpdate(double value) { maximumPenaltyUpdate = value; }
    @StringGetter(ROBUST_ERROR_THRESHOLD) public double getRobustErrorThreshold() { return robustErrorThreshold; }
    @StringSetter(ROBUST_ERROR_THRESHOLD) public void setRobustErrorThreshold(double value) { robustErrorThreshold = value; }
    @StringGetter(ROBUST_ERROR_EPSILON) public double getRobustErrorEpsilon() { return robustErrorEpsilon; }
    @StringSetter(ROBUST_ERROR_EPSILON) public void setRobustErrorEpsilon(double value) { robustErrorEpsilon = value; }
    @StringGetter(SAMPLE_SIZE_SHRINKAGE) public double getSampleSizeShrinkage() { return sampleSizeShrinkage; }
    @StringSetter(SAMPLE_SIZE_SHRINKAGE) public void setSampleSizeShrinkage(double value) { sampleSizeShrinkage = value; }
    @StringGetter(SIGN_REVERSAL_FACTOR) public double getSignReversalFactor() { return signReversalFactor; }
    @StringSetter(SIGN_REVERSAL_FACTOR) public void setSignReversalFactor(double value) { signReversalFactor = value; }
    @StringGetter(SIGN_REVERSAL_THRESHOLD) public double getSignReversalThreshold() { return signReversalThreshold; }
    @StringSetter(SIGN_REVERSAL_THRESHOLD) public void setSignReversalThreshold(double value) { signReversalThreshold = value; }
    @StringGetter(MINIMUM_GAIN_MULTIPLIER) public double getMinimumGainMultiplier() { return minimumGainMultiplier; }
    @StringSetter(MINIMUM_GAIN_MULTIPLIER) public void setMinimumGainMultiplier(double value) { minimumGainMultiplier = value; }
    @StringGetter(GAIN_RECOVERY_RATE) public double getGainRecoveryRate() { return gainRecoveryRate; }
    @StringSetter(GAIN_RECOVERY_RATE) public void setGainRecoveryRate(double value) { gainRecoveryRate = value; }
    @StringGetter(MIN_OBSERVATIONS_SPECIAL_REGION) public int getMinObservationsSpecialRegion() { return minObservationsSpecialRegion; }
    @StringSetter(MIN_OBSERVATIONS_SPECIAL_REGION) public void setMinObservationsSpecialRegion(int value) { minObservationsSpecialRegion = value; }
    @StringGetter(RESET_PENALTIES_TO_ZEROS) public boolean getResetPenaltiesToZeros() { return resetPenaltiesToZeros; }
    @StringSetter(RESET_PENALTIES_TO_ZEROS) public void setResetPenaltiesToZeros(boolean value) { resetPenaltiesToZeros = value; }

    public void applyContext(Config config) {
        regionsFile = resolvePath(config, regionsFile);
        if (version.equals("v2")) getFeatureConfig().applyContext(config);
    }

    private static String resolvePath(Config config, String path) {
        if (path.isBlank()) return path;
        URL url = ConfigGroup.getInputFileURL(config.getContext(), path);
        try { return url == null ? path : java.nio.file.Path.of(url.toURI()).toString(); }
        catch (java.net.URISyntaxException e) { throw new IllegalArgumentException("Invalid input path: "+path,e); }
    }

}
