package org.eqasim.switzerland.ch_cmdp.utils.pt;

import org.eqasim.switzerland.ch_cmdp.utils.pt.PtAnalysisConfigGroup.OutputIterations;
import org.matsim.core.config.Config;

import com.google.inject.Inject;

/** Writes pt_link_volumes.csv.gz at the iterations of PtAnalysisConfigGroup (by default, the last iteration). */
public class PTLinkVolumesAnalyser extends PtOutputAnalyser {
    public static final String PT_FILE_NAME = "pt_link_volumes.csv.gz";

    @Inject
    public PTLinkVolumesAnalyser(PTLinkVolumesHandler ptLinkVolumesHandler, Config config) {
        this(ptLinkVolumesHandler, PtAnalysisConfigGroup.get(config).getLinkVolumes());
    }

    public PTLinkVolumesAnalyser(PTLinkVolumesHandler ptLinkVolumesHandler, OutputIterations iterations) {
        super(ptLinkVolumesHandler, PT_FILE_NAME, iterations);
    }
}
