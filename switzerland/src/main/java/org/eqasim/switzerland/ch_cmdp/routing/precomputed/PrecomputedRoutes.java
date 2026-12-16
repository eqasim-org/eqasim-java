package org.eqasim.switzerland.ch_cmdp.routing.precomputed;

import com.google.inject.Inject;
import java.util.ArrayList;
import org.eqasim.switzerland.ch_cmdp.routing.ModeRoutingConfigGroup.Teleportation;
import org.eqasim.switzerland.ch_cmdp.routing.bike.BikeConfigGroup;
import org.eqasim.switzerland.ch_cmdp.routing.walk.WalkConfigGroup;
import org.matsim.api.core.v01.Identifiable;
import org.matsim.api.core.v01.Scenario;
import org.matsim.api.core.v01.population.Leg;
import org.matsim.core.config.ConfigUtils;
import org.matsim.core.config.groups.RoutingConfigGroup.TeleportedModeParams;
import org.matsim.core.router.*;
import org.matsim.facilities.ActivityFacility;
import org.matsim.facilities.FacilitiesUtils;

/** Immutable, shared CSV metrics. The row number also identifies a trip in the network-bike cache. */
public final class PrecomputedRoutes {
    public static final String TRIP_ID = "trip_id";
    public static final String PRECOMPUTED = "precomputedRouting";
    private final TripTable walk;
    private final TripTable bike;
    private final RoutingModule bikeFallback;
    private final RoutingModule walkFallback;

    @Inject public PrecomputedRoutes(Scenario scenario) {
        var config = scenario.getConfig();
        walk = PrecomputedDataModule.usesWalkFile(config) ? TripTableReader.read(config,
                ConfigUtils.addOrGetModule(config, WalkConfigGroup.class).getPrecomputed().getFile(), null) : null;
        bike = BikeConfigGroup.usesFile(config) ? TripTableReader.read(config,
                ConfigUtils.addOrGetModule(config, BikeConfigGroup.class).getPrecomputed().getFile(), walk) : null;
        walkFallback = walk == null ? null : DefaultRoutingModules.createTeleportationRouter("walk", scenario,
                config.routing().getTeleportedModeParams().get("walk"));
        bikeFallback = bike == null ? null : bikeTeleportation(scenario);
        if (walk != null || bike != null) preparePlans(scenario);
    }

    /** A network mode has no MATSim teleportation entry. Keep its fallback independent of the live config. */
    private static RoutingModule bikeTeleportation(Scenario scenario) {
        var config = scenario.getConfig();
        var settings = ConfigUtils.addOrGetModule(config, BikeConfigGroup.class);
        var values = settings.getParameterSets(Teleportation.TYPE).isEmpty()
                ? (Teleportation) settings.createParameterSet(Teleportation.TYPE) : settings.getTeleportation();
        var params = new TeleportedModeParams("bike").setTeleportedModeSpeed(values.getSpeed())
                .setBeelineDistanceFactor(values.getDistanceFactor());
        var existing = config.routing().getTeleportedModeParams().get("bike");
        if (existing != null) params.setPersonSpeedAttribute(existing.getPersonSpeedAttribute());
        return DefaultRoutingModules.createTeleportationRouter("bike", scenario, params);
    }

    float bikeTime(int row) { return bike.time(row); }
    int bikeCount() { return bike == null ? 0 : bike.size(); }

    int find(String mode, RoutingRequest request) {
        // Some link wrappers throw from getId(). Access walks must never use full-trip metrics.
        if (request.getFromFacility() instanceof LinkWrapperFacilityI
                || request.getToFacility() instanceof LinkWrapperFacilityI) return -1;
        if (request.getPerson() == null || request.getAttributes() == null
                || !(request.getFromFacility() instanceof Identifiable<?> from)
                || !(request.getToFacility() instanceof Identifiable<?> to)
                || from.getId() == null || to.getId() == null
                || from.getId().classType() != ActivityFacility.class || to.getId().classType() != ActivityFacility.class)
            return -1;
        Object tripId = request.getAttributes().getAttribute(TRIP_ID);
        var table = mode.equals("walk") ? walk : bike;
        if (tripId == null || table == null) return -1;
        return table.find(request.getPerson().getId().index(), tripId.toString(),
                from.getId().index(), to.getId().index());
    }

    /** Only the metrics change. Existing vehicle IDs, link sequences and route types survive. */
    void apply(Leg leg, int row, RoutingRequest request) {
        boolean walking = leg.getMode().equals("walk");
        double time, distance;
        if (row >= 0) {
            var table = walking ? walk : bike;
            time = table.time(row);
            distance = table.distance(row);
            leg.getAttributes().putAttribute(PRECOMPUTED, true);
        } else {
            var fallback = walking ? walkFallback : bikeFallback;
            var teleported = (Leg) fallback.calcRoute(request).getFirst();
            time = teleported.getTravelTime().seconds();
            distance = teleported.getRoute().getDistance();
            leg.getAttributes().removeAttribute(PRECOMPUTED);
        }
        leg.setTravelTime(time);
        leg.getRoute().setTravelTime(time);
        leg.getRoute().setDistance(distance);
    }

    /** Refresh complete input trips while assigning missing IDs. MissingTripRouting repairs incompatible routes. */
    private void preparePlans(Scenario scenario) {
        var indices = new ArrayList<String>();
        for (var person : scenario.getPopulation().getPersons().values()) for (var plan : person.getPlans()) {
            var trips = TripStructureUtils.getTrips(plan);
            for (int index = 0; index < trips.size(); index++) {
                var trip = trips.get(index);
                var attributes = trip.getTripAttributes();
                if (attributes.getAttribute(TRIP_ID) == null) {
                    while (indices.size() <= index) indices.add(Integer.toString(indices.size()));
                    attributes.putAttribute(TRIP_ID, indices.get(index));
                }
                Leg main = activeLeg(trip);
                if (main == null || main.getRoute() == null || !main.getTravelTime().isDefined()) continue;
                var request = DefaultRoutingRequest.of(
                        FacilitiesUtils.toFacility(trip.getOriginActivity(), scenario.getActivityFacilities()),
                        FacilitiesUtils.toFacility(trip.getDestinationActivity(), scenario.getActivityFacilities()),
                        trip.getLegsOnly().getFirst().getDepartureTime().orElse(0), person, attributes);
                apply(main, find(main.getMode(), request), request);
                if (trip.getLegsOnly().size() > 1) updateEgressDeparture(trip, main);
            }
        }
    }

    private static void updateEgressDeparture(TripStructureUtils.Trip trip, Leg main) {
        if (!main.getDepartureTime().isDefined()) return;
        double now = main.getDepartureTime().seconds() + main.getTravelTime().seconds();
        var legs = trip.getLegsOnly();
        for (int i = legs.indexOf(main) + 1; i < legs.size(); i++) {
            var leg = legs.get(i);
            leg.setDepartureTime(now);
            now += leg.getTravelTime().orElse(0);
        }
    }

    /** Exclude PT access, car access, and other multimodal chains. */
    private Leg activeLeg(TripStructureUtils.Trip trip) {
        Leg bikeLeg = null;
        for (Leg leg : trip.getLegsOnly()) {
            String routing = TripStructureUtils.getRoutingMode(leg);
            if (routing != null && !routing.equals("bike") && !routing.equals("walk")) return null;
            switch (leg.getMode()) {
                case "bike" -> {
                    if (bike == null || bikeLeg != null) return null;
                    bikeLeg = leg;
                }
                case "walk", "non_network_walk" -> { }
                default -> { return null; }
            }
        }
        if (bikeLeg != null) return bikeLeg;
        if (walk == null || trip.getLegsOnly().size() != 1) return null;
        Leg leg = trip.getLegsOnly().getFirst();
        return leg.getMode().equals("walk") && !"bike".equals(TripStructureUtils.getRoutingMode(leg)) ? leg : null;
    }
}
