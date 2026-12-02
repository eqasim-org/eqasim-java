/* Adapted from MATSim's CachedTripEstimator. Distributed under the GNU GPL v2
 * or later; see /LICENSE. Eqasim: identity keys, person-bounded lifetime and
 * primitive departure-time keys. Keep this override compatible with MATSim 2026.
 */
package org.matsim.contribs.discrete_mode_choice.model.estimation;

import java.util.Collection;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;

import org.matsim.api.core.v01.population.Person;
import org.matsim.contribs.discrete_mode_choice.model.DiscreteModeChoiceTrip;
import org.matsim.contribs.discrete_mode_choice.model.trip_based.TripEstimator;
import org.matsim.contribs.discrete_mode_choice.model.trip_based.candidates.TripCandidate;

import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import org.eqasim.core.components.calibration.writer.CalibrationVariableReferences;
import org.eqasim.core.simulation.mode_choice.utilities.TripEstimatorCacheContext;

/** Worker-local cache. Trip equality is identity; the upstream trip hash is constant. */
public class CachedTripEstimator implements TripEstimator {
    private final Map<String, IdentityHashMap<DiscreteModeChoiceTrip, Long2ObjectOpenHashMap<TripCandidate>>> cache = new HashMap<>();
    private final TripEstimator delegate;
    private final Map<String, Long2ObjectOpenHashMap<IdentityHashMap<DiscreteModeChoiceTrip,
            Long2ObjectOpenHashMap<TripCandidate>>>> contextualCache = new HashMap<>();
    private Person currentPerson;

    public CachedTripEstimator(TripEstimator delegate, Collection<String> cachedModes) {
        this.delegate = delegate;
        for (String mode : cachedModes) cache.put(mode, new IdentityHashMap<>());
    }

    @Override
    public TripCandidate estimateTrip(Person person, String mode, DiscreteModeChoiceTrip trip,
            List<TripCandidate> previousCandidates) {
        CalibrationVariableReferences.beginPerson(person);
        if (person != currentPerson) {
            for (var trips : cache.values()) trips.clear();
            contextualCache.clear();
            currentPerson = person;
        }
        var trips = cache.get(mode);
        if (trips == null) return estimateAndBind(person, mode, trip, previousCandidates);
        long context = delegate instanceof TripEstimatorCacheContext contextual
                ? contextual.getCacheContext(person, mode, trip, previousCandidates) : 0L;
        // Keep the ordinary primitive departure-time cache untouched for history-independent estimates.
        if (context != 0L) {
            var contexts = contextualCache.computeIfAbsent(mode, ignored -> new Long2ObjectOpenHashMap<>(2));
            trips = contexts.computeIfAbsent(context, ignored -> new IdentityHashMap<>());
        }
        var departures = trips.computeIfAbsent(trip, ignored -> new Long2ObjectOpenHashMap<>(2));
        long departure = (long) Math.ceil(trip.getDepartureTime());
        TripCandidate candidate = departures.get(departure);
        if (candidate == null) {
            candidate = estimateAndBind(person, mode, trip, previousCandidates);
            departures.put(departure, candidate);
        }
        return candidate;
    }

    private TripCandidate estimateAndBind(Person person, String mode, DiscreteModeChoiceTrip trip,
            List<TripCandidate> previousCandidates) {
        TripCandidate candidate = delegate.estimateTrip(person, mode, trip, previousCandidates);
        CalibrationVariableReferences.bind(candidate);
        return candidate;
    }
}
