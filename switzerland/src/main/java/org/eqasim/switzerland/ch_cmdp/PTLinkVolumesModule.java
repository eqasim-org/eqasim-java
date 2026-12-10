package org.eqasim.switzerland.ch_cmdp;

import org.eqasim.switzerland.ch_cmdp.utils.pt.PTLinkVolumesAnalyser;
import org.eqasim.switzerland.ch_cmdp.utils.pt.PTLinkVolumesHandler;
import org.eqasim.switzerland.ch_cmdp.utils.pt.PtAnalysisConfigGroup;
import org.eqasim.switzerland.ch_cmdp.utils.pt.TransitTripInfo;
import org.matsim.api.core.v01.Scenario;
import org.matsim.core.controler.AbstractModule;

import com.google.inject.Provides;
import com.google.inject.Singleton;

public class PTLinkVolumesModule extends AbstractModule{

	@SuppressWarnings("deprecation")
	@Override
	public void install() {
		// the analysis runs only in the iterations chosen in ptAnalysis (PtAnalysisConfigGroup)
		if (!PtAnalysisConfigGroup.get(getConfig()).getLinkVolumes().isEnabled()) {
			return;
		}
		addControlerListenerBinding().to(PTLinkVolumesAnalyser.class);
	}
	
	@Provides
	@Singleton
	public PTLinkVolumesHandler providePTLinkVolumesHandler(Scenario scenario) {
		return new PTLinkVolumesHandler(TransitTripInfo.byVehicle(scenario.getTransitSchedule()));
	}

}
