package org.eqasim.mode_choice;

import static org.junit.Assert.*;
import static org.mockito.Mockito.*;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Random;
import org.junit.Test;
import org.matsim.api.core.v01.Coord;
import org.matsim.api.core.v01.Id;
import org.matsim.contribs.discrete_mode_choice.components.estimators.CumulativeTourEstimator;
import org.matsim.contribs.discrete_mode_choice.components.tour_finder.TourFinder;
import org.matsim.contribs.discrete_mode_choice.model.DiscreteModeChoiceModel;
import org.matsim.contribs.discrete_mode_choice.model.DiscreteModeChoiceTrip;
import org.matsim.contribs.discrete_mode_choice.model.constraints.CompositeTourConstraint;
import org.matsim.contribs.discrete_mode_choice.model.constraints.CompositeTourConstraintFactory;
import org.matsim.contribs.discrete_mode_choice.model.mode_availability.ModeAvailability;
import org.matsim.contribs.discrete_mode_choice.model.mode_chain.ModeChainGeneratorFactory;
import org.matsim.contribs.discrete_mode_choice.model.tour_based.*;
import org.matsim.contribs.discrete_mode_choice.model.trip_based.TripEstimator;
import org.matsim.contribs.discrete_mode_choice.model.trip_based.candidates.TripCandidate;
import org.matsim.contribs.discrete_mode_choice.model.utilities.*;
import org.matsim.core.config.ConfigUtils;
import org.matsim.core.population.PopulationUtils;
import org.matsim.core.utils.timing.TimeInterpretation;
import org.matsim.utils.objectattributes.attributable.AttributesImpl;

public class TestTourHistoryBoundaries {
    @Test public void efficientTreeAndFallbackRespectConfiguredTourSplits() throws Exception {
        run(true, true); run(true, false);
    }

    @Test public void ordinaryTourEstimatorFallbackGetsTheSameBoundaries() throws Exception {
        run(false, false);
    }

    private static void run(boolean efficient, boolean chooseModes) throws Exception {
        var trips = new ArrayList<DiscreteModeChoiceTrip>();
        for (int i = 0; i < 4; i++) {
            // Deliberately no home activities: the supplied tour finder owns these boundaries.
            var origin = PopulationUtils.createActivityFromCoord("other", new Coord(i * 100, 0));
            origin.setLinkId(Id.createLinkId("l" + i));
            origin.setEndTime(1000 + i * 100);
            var destination = PopulationUtils.createActivityFromCoord("other", new Coord((i + 1) * 100, 0));
            destination.setLinkId(Id.createLinkId("l" + (i + 1)));
            trips.add(new DiscreteModeChoiceTrip(origin, destination, "car_passenger", List.of(), 0, i, i, new AttributesImpl()));
        }
        TourFinder finder = ignored -> List.of(trips.subList(0, 2), trips.subList(2, 4));
        ModeAvailability availability = (person, ignored) -> List.of("car_passenger");
        var time = TimeInterpretation.create(ConfigUtils.createConfig());
        var observed = new ArrayList<Integer>();
        TripEstimator delegate = (person, mode, trip, previous) -> {
            int index = trip.getIndex();
            assertEquals(index, previous.size());
            assertEquals(index < 2 ? 0 : 2, trip.getTourStartIndex());
            boolean anyPassengerInTour = previous.subList(trip.getTourStartIndex(), previous.size()).stream()
                    .anyMatch(candidate -> candidate.getMode().equals("car_passenger"));
            assertEquals(index % 2 == 1, anyPassengerInTour);
            observed.add(index);
            var candidate = mock(TripCandidate.class);
            when(candidate.getMode()).thenReturn(mode); when(candidate.getDuration()).thenReturn(60.0);
            return candidate;
        };
        var estimator = new CumulativeTourEstimator(delegate, time);
        var constraint = mock(CompositeTourConstraint.class);
        when(constraint.getConstraints()).thenReturn(List.of());
        var constraints = mock(CompositeTourConstraintFactory.class);
        when(constraints.createConstraint(any(), anyList(), anyCollection())).thenReturn(constraint);
        UtilitySelectorFactory selectors = (person, ignored) -> {
            var candidates = new ArrayList<UtilityCandidate>();
            return new UtilitySelector() {
                @Override public void addCandidate(UtilityCandidate candidate) { candidates.add(candidate); }
                @Override public Optional<UtilityCandidate> select(Random random) { return candidates.stream().findFirst(); }
            };
        };
        var chains = mock(ModeChainGeneratorFactory.class);
        DiscreteModeChoiceModel model = efficient
                ? new EfficientTourBasedModel(estimator, availability, constraints, finder, (p,t) -> chooseModes,
                        selectors, chains, DiscreteModeChoiceModel.FallbackBehaviour.EXCEPTION, time)
                : new TourBasedModel(estimator, availability, constraints, finder, (p,t) -> chooseModes,
                        selectors, chains, DiscreteModeChoiceModel.FallbackBehaviour.EXCEPTION, time);
        var person = PopulationUtils.getFactory().createPerson(Id.createPersonId("tours"));
        assertEquals(4, model.chooseModes(person, trips, new Random(1)).size());
        assertEquals(List.of(0, 1, 2, 3), observed);
    }
}
