package org.eqasim.core.components.network_calibration.penaltyCalibrationV2;

import java.util.Map;
import org.matsim.core.config.ReflectiveConfigGroup;

/** Optional V2 tuning, nested inside costCalibration; activation and schedule stay in the parent. */
public final class FeaturePenaltyConfigGroup extends ReflectiveConfigGroup {
    public static final String GROUP_NAME = "penaltyCalibrationV2";
    private double regularization = 0.05;
    private double regionalRegularization = 0.5;
    private double smoothing = 0.3;
    private int noImprovementPatience = 3;
    private String coefficientsFile = "";
    @StringGetter("coefficientsFile") public String getCoefficientsFile() { return coefficientsFile; }
    @StringSetter("coefficientsFile") public void setCoefficientsFile(String value) { coefficientsFile = value; }
    public void applyContext(org.matsim.core.config.Config config) {
        if (!coefficientsFile.isBlank()) {
            try { coefficientsFile = java.nio.file.Path.of(org.matsim.core.config.ConfigGroup.getInputFileURL(
                    config.getContext(), coefficientsFile).toURI()).toString(); }
            catch (java.net.URISyntaxException e) { throw new IllegalArgumentException("Invalid coefficientsFile", e); }
        }
    }

    public FeaturePenaltyConfigGroup() { super(GROUP_NAME); }

    @StringGetter("regularization") public double getRegularization() { return regularization; }
    @StringSetter("regularization") public void setRegularization(double value) {
        requirePositive("regularization", value);
        regularization = value;
    }
    @StringGetter("regionalRegularization") public double getRegionalRegularization() { return regionalRegularization; }
    @StringSetter("regionalRegularization") public void setRegionalRegularization(double value) {
        requirePositive("regionalRegularization", value);
        regionalRegularization = value;
    }
    @StringGetter("smoothing") public double getSmoothing() { return smoothing; }
    @StringSetter("smoothing") public void setSmoothing(double value) {
        requirePositive("smoothing", value);
        if (value > 1) throw new IllegalArgumentException("V2 smoothing must be in (0, 1]");
        smoothing = value;
    }
    @StringGetter("noImprovementPatience") public int getNoImprovementPatience() { return noImprovementPatience; }
    @StringSetter("noImprovementPatience") public void setNoImprovementPatience(int value) {
        if (value < 1) throw new IllegalArgumentException("V2 noImprovementPatience must be positive");
        noImprovementPatience = value;
    }

    @Override public Map<String, String> getComments() {
        var comments = super.getComments();
        comments.put("coefficientsFile", "Optional explicit legacy JSON input, relative to config. Normally use the model embedded in regionsFile.");
        comments.put("regularization", "Ridge strength for shared road and city-centre effects (default: 0.05)");
        comments.put("regionalRegularization", "Ridge strength shrinking region-by-road corrections towards zero (default: 0.5)");
        comments.put("smoothing", "Weight of the latest simulated count in the per-iteration moving average (default: 0.3)");
        comments.put("noImprovementPatience", "Scheduled evaluations without improvement before restoring the best evaluated coefficients and reducing the step (default: 3)");
        return comments;
    }

    private static void requirePositive(String name, double value) {
        if (!Double.isFinite(value) || value <= 0) throw new IllegalArgumentException("V2 " + name + " must be finite and positive");
    }
}
