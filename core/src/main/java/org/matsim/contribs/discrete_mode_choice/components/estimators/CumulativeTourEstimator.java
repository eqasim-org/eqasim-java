/* Adapted from MATSim's CumulativeTourEstimator, distributed under GNU GPL v2 or later.
 * Eqasim: expose the preceding candidate sequence consistently with EfficientTourBasedModel,
 * while marking the current tour boundary. Review against MATSim on dependency upgrades.
 */
package org.matsim.contribs.discrete_mode_choice.components.estimators;

import java.util.ArrayList;
import java.util.List;
import org.matsim.api.core.v01.population.Person;
import org.matsim.contribs.discrete_mode_choice.model.DiscreteModeChoiceTrip;
import org.matsim.contribs.discrete_mode_choice.model.tour_based.DefaultTourCandidate;
import org.matsim.contribs.discrete_mode_choice.model.tour_based.TourCandidate;
import org.matsim.contribs.discrete_mode_choice.model.tour_based.TourEstimator;
import org.matsim.contribs.discrete_mode_choice.model.trip_based.TripEstimator;
import org.matsim.contribs.discrete_mode_choice.model.trip_based.candidates.TripCandidate;
import org.matsim.core.utils.timing.TimeInterpretation;
import org.matsim.core.utils.timing.TimeTracker;

public class CumulativeTourEstimator implements TourEstimator {
    private final TripEstimator delegate;
    private final TimeInterpretation timeInterpretation;

    public CumulativeTourEstimator(TripEstimator delegate, TimeInterpretation timeInterpretation) {
        this.delegate = delegate;
        this.timeInterpretation = timeInterpretation;
    }

    public TripEstimator getDelegate() { return delegate; }

    @Override
    public TourCandidate estimateTour(Person person, List<String> modes, List<DiscreteModeChoiceTrip> trips,
            List<TourCandidate> previousTours) {
        var current = new ArrayList<TripCandidate>(trips.size());
        var previous = new ArrayList<TripCandidate>();
        for (TourCandidate tour : previousTours) previous.addAll(tour.getTripCandidates());
        int tourStart = previous.size();
        var tracker = new TimeTracker(timeInterpretation);
        tracker.setTime(trips.getFirst().getDepartureTime());
        double utility = 0.0;
        for (int i = 0; i < modes.size(); i++) {
            var trip = trips.get(i);
            trip.setTourStartIndex(tourStart);
            if (i > 0) {
                tracker.addActivity(trip.getOriginActivity());
                trip.setDepartureTime(tracker.getTime().seconds());
            }
            var candidate = delegate.estimateTrip(person, modes.get(i), trip, previous);
            utility += candidate.getUtility();
            tracker.addDuration(candidate.getDuration());
            current.add(candidate);
            previous.add(candidate);
        }
        return new DefaultTourCandidate(utility, current);
    }
}
