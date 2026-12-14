package org.eqasim.switzerland.ch_cmdp.routing.adaptive_schedule;

import java.util.Map;
import org.matsim.core.config.ReflectiveConfigGroup;

/** Optional feedback from simulated stop times to routing only. */
public final class AdaptiveScheduleConfigGroup extends ReflectiveConfigGroup {
    public static final String GROUP_NAME = "adaptiveSchedule";
    public AdaptiveScheduleConfigGroup() { super(GROUP_NAME); }
    private boolean enabled = false;
    @StringGetter("enabled") public boolean isEnabled() { return enabled; }
    @StringSetter("enabled") public void setEnabled(boolean value) { enabled = value; }
    private int updateInterval = 5;
    @StringGetter("updateInterval") public int getUpdateInterval() { return updateInterval; }
    @StringSetter("updateInterval") public void setUpdateInterval(int value) { updateInterval = value; }
    private int minimumObservations = 3;
    @StringGetter("minimumObservations") public int getMinimumObservations() { return minimumObservations; }
    @StringSetter("minimumObservations") public void setMinimumObservations(int value) { minimumObservations = value; }
    private double learningRate = 0.5;
    @StringGetter("learningRate") public double getLearningRate() { return learningRate; }
    @StringSetter("learningRate") public void setLearningRate(double value) { learningRate = value; }
    private double maximumDelaySeconds = 3600;
    @StringGetter("maximumDelaySeconds") public double getMaximumDelaySeconds() { return maximumDelaySeconds; }
    @StringSetter("maximumDelaySeconds") public void setMaximumDelaySeconds(double value) { maximumDelaySeconds = value; }
    private String modes = "";
    @StringGetter("modes") public String getModes() { return modes; }
    @StringSetter("modes") public void setModes(String value) { modes = value; }
    private boolean updateAtLastIteration = true;
    @StringGetter("updateAtLastIteration") public boolean isUpdateAtLastIteration() { return updateAtLastIteration; }
    @StringSetter("updateAtLastIteration") public void setUpdateAtLastIteration(boolean value) { updateAtLastIteration = value; }
    private boolean writeOriginalSchedule = true;
    @StringGetter("writeOriginalSchedule") public boolean isWriteOriginalSchedule() { return writeOriginalSchedule; }
    @StringSetter("writeOriginalSchedule") public void setWriteOriginalSchedule(boolean value) { writeOriginalSchedule = value; }
    private boolean writeAdaptiveSchedule = true;
    @StringGetter("writeAdaptiveSchedule") public boolean isWriteAdaptiveSchedule() { return writeAdaptiveSchedule; }
    @StringSetter("writeAdaptiveSchedule") public void setWriteAdaptiveSchedule(boolean value) { writeAdaptiveSchedule = value; }
    public void validate() {
        if (updateInterval < 1 || minimumObservations < 1 || !Double.isFinite(learningRate)
                || learningRate <= 0 || learningRate > 1 || !Double.isFinite(maximumDelaySeconds) || maximumDelaySeconds < 0)
            throw new IllegalArgumentException("Invalid adaptiveSchedule interval, sample count, learning rate or maximum delay");
    }
    @Override public Map<String, String> getComments() {
        var comments = super.getComments();
        comments.put("enabled", "Enable learned routing times; operating timetable is never modified.");
        comments.put("updateInterval", "Update after this many completed iterations, relative to controller.firstIteration; must be positive.");
        comments.put("minimumObservations", "Minimum arrival or departure observations per route stop and update window.");
        comments.put("learningRate", "Exponential smoothing weight for a new window mean, in (0,1].");
        comments.put("maximumDelaySeconds", "Clamp each observed delay to [0,this value]; early running is not predicted.");
        comments.put("modes", "Comma-separated PT service modes to adapt; empty selects all network-simulated PT service modes.");
        comments.put("updateAtLastIteration", "Also learn from the final partial window before exporting the adaptive timetable.");
        comments.put("writeOriginalSchedule", "Write original_transitSchedule.xml.gz at normal shutdown.");
        comments.put("writeAdaptiveSchedule", "Write adaptive_transitSchedule.xml.gz at normal shutdown (expected times, not an optimized service).");
        return comments;
    }
}
