package org.eqasim.switzerland.ch_cmdp.utils.pt;

import org.eqasim.switzerland.ch_cmdp.utils.pt.PtAnalysisConfigGroup.OutputIterations;
import org.matsim.core.config.Config;

import com.google.inject.Inject;

/**
 * Writes pt_passenger_counts.csv.gz at the iterations of PtAnalysisConfigGroup (by default, at half the last iteration
 * and at the last iteration).
 */
public class PTPassengerAnalyser extends PtOutputAnalyser {
    public static final String PT_FILE_NAME = "pt_passenger_counts.csv.gz";

    @Inject
    public PTPassengerAnalyser(PTPassengerCountingHandler ptPassengerCountingHandler, Config config) {
        this(ptPassengerCountingHandler, PtAnalysisConfigGroup.get(config).getPassengerCounts());
    }

    /** With the default iterations: the midpoint and the last iteration. */
    public PTPassengerAnalyser(PTPassengerCountingHandler ptPassengerCountingHandler) {
        this(ptPassengerCountingHandler, new PtAnalysisConfigGroup().getPassengerCounts());
    }

    public PTPassengerAnalyser(PTPassengerCountingHandler ptPassengerCountingHandler, OutputIterations iterations) {
        super(ptPassengerCountingHandler, PT_FILE_NAME, iterations);
    }
}
