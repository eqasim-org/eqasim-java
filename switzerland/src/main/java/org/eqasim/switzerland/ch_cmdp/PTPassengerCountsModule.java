package org.eqasim.switzerland.ch_cmdp;

import org.eqasim.switzerland.ch_cmdp.utils.pt.PTPassengerAnalyser;
import org.eqasim.switzerland.ch_cmdp.utils.pt.PTPassengerCountingHandler;
import org.eqasim.switzerland.ch_cmdp.utils.pt.PtAnalysisConfigGroup;
import org.eqasim.switzerland.ch_cmdp.utils.pt.TransitTripInfo;
import org.matsim.api.core.v01.Scenario;
import org.matsim.core.controler.AbstractModule;
import org.matsim.pt.transitSchedule.api.TransitSchedule;

import com.google.inject.Provides;
import com.google.inject.Singleton;

public class PTPassengerCountsModule extends AbstractModule{

	@SuppressWarnings("deprecation")
	@Override
	public void install() {
		// the analysis runs only in the iterations chosen in ptAnalysis (PtAnalysisConfigGroup)
		if (!PtAnalysisConfigGroup.get(getConfig()).getPassengerCounts().isEnabled()) {
			return;
		}
		addControlerListenerBinding().to(PTPassengerAnalyser.class);
	}
	
	@Provides
	@Singleton
	public PTPassengerCountingHandler providePTPassengerHandler(Scenario scenario) {
		TransitSchedule schedule = scenario.getTransitSchedule();
		return new PTPassengerCountingHandler(TransitTripInfo.byVehicle(schedule), schedule);
	}

}
