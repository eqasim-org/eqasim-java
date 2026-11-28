package org.eqasim.core.simulation.mode_choice.utilities;

import java.util.List;
import org.matsim.api.core.v01.population.Person;
import org.matsim.contribs.discrete_mode_choice.model.DiscreteModeChoiceTrip;
import org.matsim.contribs.discrete_mode_choice.model.trip_based.candidates.TripCandidate;

/** Identifies the preceding-choice state that can change an otherwise identical trip estimate. */
public interface TripEstimatorCacheContext {
    long getCacheContext(Person person, String mode, DiscreteModeChoiceTrip trip, List<TripCandidate> previousTrips);
}
