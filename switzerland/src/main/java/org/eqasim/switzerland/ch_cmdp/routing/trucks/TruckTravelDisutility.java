package org.eqasim.switzerland.ch_cmdp.routing.trucks;

import org.matsim.api.core.v01.network.Link;
import org.matsim.api.core.v01.population.Person;
import org.matsim.core.router.util.TravelDisutility;
import org.matsim.vehicles.Vehicle;
import org.eqasim.core.tools.random.Normal;
import org.eqasim.switzerland.ch_cmdp.routing.tolls.Tolls;
import org.eqasim.switzerland.ch_cmdp.routing.tolls.MarginalCostOfTolls;
import org.eqasim.switzerland.ch_cmdp.routing.tolls.borderCrossingLinks;
import org.matsim.core.router.util.TravelTime;
import org.eqasim.core.components.routing.MinimumCostKeyProvider;

/** Self-contained truck cost in seconds. Edit the formula/helpers here to change truck preferences. */
public final class TruckTravelDisutility implements TravelDisutility, MinimumCostKeyProvider {
    private final TravelTime travelTime;
    private final double distanceWeight;
    private final double sigma;
    private final long seed;
    private final Tolls tolls;
    private final MarginalCostOfTolls marginalCostOfTolls;
    private final borderCrossingLinks borderCrossings;
    private final TruckLinkData linkData;
    private record MinimumCosts(double distanceWeight, boolean noisy,
            borderCrossingLinks borders, TruckLinkData linkData) { }

    @Override public Object minimumCostKey() {
        return new MinimumCosts(distanceWeight, sigma > 1e-6, borderCrossings, linkData);
    }

    public TruckTravelDisutility(TravelTime travelTime, double distanceWeight, double sigma, long seed,
            Tolls tolls, MarginalCostOfTolls marginalCostOfTolls, borderCrossingLinks borderCrossings) {
        this(travelTime, distanceWeight, sigma, seed, tolls, marginalCostOfTolls, borderCrossings, null);
    }

    TruckTravelDisutility(TravelTime travelTime, double distanceWeight, double sigma, long seed,
            Tolls tolls, MarginalCostOfTolls marginalCostOfTolls, borderCrossingLinks borderCrossings,
            TruckLinkData linkData) {
        this.travelTime = travelTime;
        this.distanceWeight = distanceWeight;
        this.sigma = sigma;
        this.seed = seed;
        this.tolls = tolls;
        this.marginalCostOfTolls = marginalCostOfTolls;
        this.borderCrossings = borderCrossings;
        this.linkData = linkData;
    }

    @Override public double getLinkTravelDisutility(Link link, double time, Person person, Vehicle vehicle) {
        // No car disutility or RoutingPenalty is called. Only the observed travel-time input is shared.
        double timeCost = travelTime.getLinkTravelTime(link, time, person, vehicle);
        double distanceCost = distanceCost(link);
        return (timeCost + distanceCost) * routingMultiplier(link, person)
                // + tollCost(link, vehicle)
                + cachedRoadClassPenalty(link)
                + borderCrossings.getDisutility(link);
    }

    @Override public double getLinkMinimumTravelDisutility(Link link) {
        // Tolls are nonnegative. Account for the random multiplier's floor to keep ALT bounds valid.
        double minimumMultiplier = sigma > 1e-6 ? 1e-3 : 1.0;
        return (link.getLength() / link.getFreespeed() + distanceCost(link)) * minimumMultiplier
                + cachedRoadClassPenalty(link) + borderCrossings.getDisutility(link);
    }

    private double distanceCost(Link link) { return distanceWeight * (link.getLength() / 100.0); }

    private double routingMultiplier(Link link, Person person) {
        if (sigma <= 1e-6) return 1.0;
        return Math.max(1.0 + sigma * Normal.get(link.getId().toString(), person.getId().toString(), seed), 1e-3);
    }

    private double tollCost(Link link, Vehicle vehicle) {
        double toll = tolls.getToll(link);
        return toll > 0 ? toll * marginalCostOfTolls.getMarginalCostOfTolls(vehicle) : 0.0;
    }

    /** Read current freespeed on every call so freespeed calibration cannot leave stale penalties. */
    public static double roadClassPenalty(Link link) {
        return TruckLinkData.penalty(link, TruckLinkData.category(link));
    }

    private double cachedRoadClassPenalty(Link link) {
        return linkData == null ? roadClassPenalty(link) : linkData.roadClassPenalty(link);
    }
}
