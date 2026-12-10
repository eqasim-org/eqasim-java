package org.eqasim.switzerland.ch_cmdp.utils.pt;

import java.util.Map;

import org.matsim.core.config.Config;
import org.matsim.core.config.ConfigUtils;
import org.matsim.core.config.ReflectiveConfigGroup;

/**
 * When the PT analyses write their outputs: pt_passenger_counts.csv.gz (PTPassengerAnalyser) and pt_link_volumes.csv.gz
 * (PTLinkVolumesAnalyser). Each output is written every interval iterations (iterations divisible by the interval,
 * 0: none), at the midpoint (half the last iteration) and at the last iteration, as chosen. The last iteration writes
 * to the output directory, the other iterations to their iteration directory (ITERS/it.N/N.pt_...). The events of the
 * other iterations are not analysed at all.
 */
public final class PtAnalysisConfigGroup extends ReflectiveConfigGroup {
    public static final String GROUP_NAME = "ptAnalysis";

    private static final String PASSENGER_COUNTS_INTERVAL = "passengerCountsInterval";
    private static final String PASSENGER_COUNTS_AT_MIDPOINT = "passengerCountsAtMidpoint";
    private static final String PASSENGER_COUNTS_AT_LAST_ITERATION = "passengerCountsAtLastIteration";
    private static final String LINK_VOLUMES_INTERVAL = "linkVolumesInterval";
    private static final String LINK_VOLUMES_AT_MIDPOINT = "linkVolumesAtMidpoint";
    private static final String LINK_VOLUMES_AT_LAST_ITERATION = "linkVolumesAtLastIteration";

    private int passengerCountsInterval = 0;
    private boolean passengerCountsAtMidpoint = true;
    private boolean passengerCountsAtLastIteration = true;
    private int linkVolumesInterval = 0;
    private boolean linkVolumesAtMidpoint = false;
    private boolean linkVolumesAtLastIteration = true;

    public PtAnalysisConfigGroup() {
        super(GROUP_NAME);
    }

    public static PtAnalysisConfigGroup get(Config config) {
        return ConfigUtils.addOrGetModule(config, PtAnalysisConfigGroup.class);
    }

    /** The iterations of an output: every interval iterations (0: none), the midpoint, the last iteration. */
    public record OutputIterations(int interval, boolean midpoint, boolean lastIteration) {
        public static final OutputIterations LAST_ITERATION = new OutputIterations(0, false, true);

        public OutputIterations {
            nonnegative("interval", interval);
        }

        public boolean isActive(int iteration, int last) {
            return (interval > 0 && iteration % interval == 0)
                    || (midpoint && iteration == last / 2)
                    || (lastIteration && iteration == last);
        }

        public boolean isEnabled() {
            return interval > 0 || midpoint || lastIteration;
        }
    }

    public OutputIterations getPassengerCounts() {
        return new OutputIterations(passengerCountsInterval, passengerCountsAtMidpoint, passengerCountsAtLastIteration);
    }

    public OutputIterations getLinkVolumes() {
        return new OutputIterations(linkVolumesInterval, linkVolumesAtMidpoint, linkVolumesAtLastIteration);
    }

    @StringGetter(PASSENGER_COUNTS_INTERVAL)
    public int getPassengerCountsInterval() {
        return passengerCountsInterval;
    }

    @StringSetter(PASSENGER_COUNTS_INTERVAL)
    public void setPassengerCountsInterval(int value) {
        passengerCountsInterval = nonnegative(PASSENGER_COUNTS_INTERVAL, value);
    }

    @StringGetter(PASSENGER_COUNTS_AT_MIDPOINT)
    public boolean getPassengerCountsAtMidpoint() {
        return passengerCountsAtMidpoint;
    }

    @StringSetter(PASSENGER_COUNTS_AT_MIDPOINT)
    public void setPassengerCountsAtMidpoint(boolean value) {
        passengerCountsAtMidpoint = value;
    }

    @StringGetter(PASSENGER_COUNTS_AT_LAST_ITERATION)
    public boolean getPassengerCountsAtLastIteration() {
        return passengerCountsAtLastIteration;
    }

    @StringSetter(PASSENGER_COUNTS_AT_LAST_ITERATION)
    public void setPassengerCountsAtLastIteration(boolean value) {
        passengerCountsAtLastIteration = value;
    }

    @StringGetter(LINK_VOLUMES_INTERVAL)
    public int getLinkVolumesInterval() {
        return linkVolumesInterval;
    }

    @StringSetter(LINK_VOLUMES_INTERVAL)
    public void setLinkVolumesInterval(int value) {
        linkVolumesInterval = nonnegative(LINK_VOLUMES_INTERVAL, value);
    }

    @StringGetter(LINK_VOLUMES_AT_MIDPOINT)
    public boolean getLinkVolumesAtMidpoint() {
        return linkVolumesAtMidpoint;
    }

    @StringSetter(LINK_VOLUMES_AT_MIDPOINT)
    public void setLinkVolumesAtMidpoint(boolean value) {
        linkVolumesAtMidpoint = value;
    }

    @StringGetter(LINK_VOLUMES_AT_LAST_ITERATION)
    public boolean getLinkVolumesAtLastIteration() {
        return linkVolumesAtLastIteration;
    }

    @StringSetter(LINK_VOLUMES_AT_LAST_ITERATION)
    public void setLinkVolumesAtLastIteration(boolean value) {
        linkVolumesAtLastIteration = value;
    }

    private static int nonnegative(String name, int value) {
        if (value < 0) {
            throw new IllegalArgumentException(name + " must be 0 (no periodic output) or positive");
        }
        return value;
    }

    @Override
    public Map<String, String> getComments() {
        var comments = super.getComments();
        String interval = "Write %s every N iterations (iterations divisible by N, e.g. 1: every iteration, 10: 0, 10, "
                + "20, ...); 0: no periodic output. Written to ITERS/it.N, except at the last iteration.";
        comments.put(PASSENGER_COUNTS_INTERVAL, String.format(interval, "pt_passenger_counts.csv.gz"));
        comments.put(PASSENGER_COUNTS_AT_MIDPOINT,
                "Also write the passenger counts at half the last iteration (lastIteration / 2).");
        comments.put(PASSENGER_COUNTS_AT_LAST_ITERATION,
                "Also write the passenger counts at the last iteration, in the output directory.");
        comments.put(LINK_VOLUMES_INTERVAL, String.format(interval, "pt_link_volumes.csv.gz"));
        comments.put(LINK_VOLUMES_AT_MIDPOINT,
                "Also write the PT link volumes at half the last iteration (lastIteration / 2).");
        comments.put(LINK_VOLUMES_AT_LAST_ITERATION,
                "Also write the PT link volumes at the last iteration, in the output directory. "
                        + "The link volumes need physical PT vehicles (QSim), they are not computed with DSim.");
        return comments;
    }
}
