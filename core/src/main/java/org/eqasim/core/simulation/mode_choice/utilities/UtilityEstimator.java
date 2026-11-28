package org.eqasim.core.simulation.mode_choice.utilities;

import java.util.List;

import org.matsim.api.core.v01.population.Person;
import org.matsim.api.core.v01.population.PlanElement;
import org.matsim.contribs.discrete_mode_choice.model.DiscreteModeChoiceTrip;
import org.matsim.contribs.discrete_mode_choice.model.trip_based.candidates.TripCandidate;

public interface UtilityEstimator {
	double estimateUtility(Person person, DiscreteModeChoiceTrip trip, List<? extends PlanElement> elements);

	/** Existing estimators remain independent of earlier choices unless they explicitly opt in. */
	default double estimateUtility(Person person, DiscreteModeChoiceTrip trip, List<TripCandidate> previousTrips,
			List<? extends PlanElement> elements) {
		return estimateUtility(person, trip, elements);
	}

	default long getCacheContext(Person person, DiscreteModeChoiceTrip trip, List<TripCandidate> previousTrips) {
		return 0L;
	}
}
