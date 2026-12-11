package org.eqasim.switzerland.ch_cmdp.routing.tolls;

import org.matsim.api.core.v01.network.Link;
import org.matsim.api.core.v01.population.Person;
import org.matsim.core.router.util.TravelDisutility;
import org.matsim.vehicles.Vehicle;
import org.eqasim.core.components.routing.MinimumCostKeyProvider;

public class EqasimTollsTravelDisutility implements TravelDisutility, MinimumCostKeyProvider {
    private final TravelDisutility delegate;
    private final Tolls tolls;
    private final MarginalCostOfTolls marginalCostOfTolls;
    private final borderCrossingLinks borderCrossings;
    private record MinimumCosts(Object delegate, borderCrossingLinks borders) { }

    @Override public Object minimumCostKey() {
        Object key = MinimumCostKeyProvider.keyOf(delegate);
        // Tolls affect the actual cost only; the immutable border index affects both.
        return getClass() == EqasimTollsTravelDisutility.class && key != null
                ? new MinimumCosts(key, borderCrossings) : null;
    }

    public EqasimTollsTravelDisutility(TravelDisutility delegate, Tolls tolls, MarginalCostOfTolls marginalCostOfTolls,
            borderCrossingLinks borderCrossings) {
        this.delegate = delegate;
        this.tolls = tolls;
        this.marginalCostOfTolls = marginalCostOfTolls;
        this.borderCrossings = borderCrossings;
    }

    @Override
    public double getLinkTravelDisutility(Link link, double time, Person person, Vehicle vehicle) {
        double disutility = delegate.getLinkTravelDisutility(link, time, person, vehicle) + borderCrossings.getDisutility(link);
        double linkCost = tolls.getToll(link);
        if (linkCost>0){
            return disutility+linkCost * marginalCostOfTolls.getMarginalCostOfTolls(vehicle);
        }
        return disutility;
    }

    @Override
    public double getLinkMinimumTravelDisutility(Link link) {
        return delegate.getLinkMinimumTravelDisutility(link) + borderCrossings.getDisutility(link);
    }
}
