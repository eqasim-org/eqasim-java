package org.eqasim.core.scenario.cutter.population;

import java.util.List;
import java.util.concurrent.atomic.LongAdder;

import org.apache.logging.log4j.LogManager;
import org.matsim.api.core.v01.Scenario;
import org.matsim.api.core.v01.TransportMode;
import org.matsim.api.core.v01.population.Leg;
import org.matsim.api.core.v01.population.Person;
import org.matsim.api.core.v01.population.Plan;
import org.matsim.api.core.v01.population.PlanElement;
import org.matsim.core.population.algorithms.ParallelPersonAlgorithmUtils;
import org.matsim.core.population.algorithms.PersonAlgorithm;
import org.matsim.core.config.Config;
import org.matsim.core.population.routes.NetworkRoute;
import org.matsim.core.router.TripRouter;
import org.matsim.core.router.RoutingModule;
import org.matsim.core.router.DefaultRoutingRequest;
import org.matsim.core.router.TripStructureUtils;
import org.matsim.core.router.TripStructureUtils.Trip;
import org.matsim.core.utils.timing.TimeInterpretation;
import org.matsim.core.utils.timing.TimeTracker;
import org.matsim.facilities.FacilitiesUtils;

import com.google.inject.Inject;
import com.google.inject.Provider;
import com.google.inject.name.Named;

/** Prepare only missing network-bike routes before the cutter validates and locates crossings. */
public final class MissingBikeRoutes {
    private MissingBikeRoutes() { }

    public static boolean isEnabled(Config config) {
        return config.qsim().getMainModes().contains(TransportMode.bike)
                && config.routing().getNetworkModes().contains(TransportMode.bike);
    }

    public static boolean hasMissingRoutes(Scenario scenario) {
        if (!isEnabled(scenario.getConfig())) return false;
        return scenario.getPopulation().getPersons().values().stream().anyMatch(person -> person.getPlans().stream()
                .anyMatch(plan -> TripStructureUtils.getTrips(plan).stream().anyMatch(trip -> needsRouting(trip, scenario))));
    }

    private static boolean needsRouting(Trip trip, Scenario scenario) {
        if (!TransportMode.bike.equals(TripStructureUtils.identifyMainMode(trip.getTripElements()))) return false;
        boolean networkBike = false;
        for (Leg leg : trip.getLegsOnly()) {
            if (leg.getRoute() == null) return true;
            if (TransportMode.bike.equals(leg.getMode())) {
                if (!(leg.getRoute() instanceof NetworkRoute route)) return true;
                if (route.getStartLinkId() == null || route.getEndLinkId() == null) return true;
                var from = scenario.getNetwork().getLinks().get(route.getStartLinkId());
                var to = scenario.getNetwork().getLinks().get(route.getEndLinkId());
                if (from == null || to == null || !from.getAllowedModes().contains(TransportMode.bike)
                        || !to.getAllowedModes().contains(TransportMode.bike)) return true;
                networkBike = true;
            }
        }
        return !networkBike;
    }

    /** Router instances are private to workers and are created only when some bike trips need repair. */
    public static void run(Scenario scenario, int threads, Provider<Worker> workers) {
        if (threads < 1) throw new IllegalArgumentException("threads must be positive");
        if (!hasMissingRoutes(scenario)) return;
        var repaired = new LongAdder();
        ParallelPersonAlgorithmUtils.run(scenario.getPopulation(), threads,
                (ParallelPersonAlgorithmUtils.PersonAlgorithmProvider) () -> new PersonAlgorithm() {
                    private Worker worker;
                    @Override public void run(Person person) {
                        for (Plan plan : person.getPlans()) {
                            if (TripStructureUtils.getTrips(plan).stream().noneMatch(trip -> needsRouting(trip, scenario))) continue;
                            if (worker == null) {
                                synchronized (workers) { worker = workers.get(); }
                            }
                            repaired.add(worker.run(plan));
                        }
                    }
                });
        LogManager.getLogger(MissingBikeRoutes.class).info("Routed {} missing network-bike trips before cutting", repaired.sum());
    }

    public static final class Worker {
        private final Scenario scenario;
        private final RoutingModule router;
        private final TimeInterpretation time;

        @Inject public Worker(Scenario scenario, @Named(TransportMode.bike) RoutingModule router, TimeInterpretation time) {
            this.scenario = scenario;
            this.router = router;
            this.time = time;
        }

        /** Use only the configured bike router, preserving all complete trips and other modes. */
        public long run(Plan plan) {
            var tracker = new TimeTracker(time);
            long repaired = 0;
            for (Trip trip : TripStructureUtils.getTrips(plan)) {
                tracker.addActivity(trip.getOriginActivity());
                List<? extends PlanElement> elements = trip.getTripElements();
                if (needsRouting(trip, scenario)) {
                    if (tracker.getTime().isUndefined()) {
                        throw new IllegalStateException("Undefined departure time for bike trip of " + plan.getPerson().getId());
                    }
                    elements = router.calcRoute(DefaultRoutingRequest.of(
                            FacilitiesUtils.toFacility(trip.getOriginActivity(), scenario.getActivityFacilities()),
                            FacilitiesUtils.toFacility(trip.getDestinationActivity(), scenario.getActivityFacilities()),
                            tracker.getTime().seconds(), plan.getPerson(), trip.getTripAttributes()));
                    if (elements == null || elements.stream().noneMatch(element -> element instanceof Leg leg
                            && TransportMode.bike.equals(leg.getMode()) && leg.getRoute() instanceof NetworkRoute)) {
                        throw new IllegalStateException("No network-bike route for person " + plan.getPerson().getId());
                    }
                    TripStructureUtils.getLegs(elements).forEach(leg -> leg.setRoutingMode(TransportMode.bike));
                    org.matsim.core.router.PlanRouter.putVehicleFromOldTripIntoNewTripIfMeaningful(trip, elements);
                    TripRouter.insertTrip(plan, trip.getOriginActivity(), elements, trip.getDestinationActivity());
                    repaired++;
                }
                tracker.addElements(elements);
            }
            return repaired;
        }
    }
}
