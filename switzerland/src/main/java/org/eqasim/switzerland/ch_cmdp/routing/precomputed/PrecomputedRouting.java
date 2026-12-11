package org.eqasim.switzerland.ch_cmdp.routing.precomputed;

import java.util.List;
import java.util.function.Supplier;
import org.matsim.api.core.v01.population.PlanElement;
import org.matsim.core.population.PopulationUtils;
import org.matsim.core.population.routes.RouteUtils;
import org.matsim.core.router.RoutingModule;
import org.matsim.core.router.RoutingRequest;

/** Teleported full-trip metrics with a lazy fallback for unmatched requests, including access/egress. */
public final class PrecomputedRouting implements RoutingModule {
    private final String mode;
    private final PrecomputedRoutes data;
    private final Supplier<RoutingModule> factory;
    private RoutingModule delegate;

    public static RoutingModule teleportation(String mode, PrecomputedRoutes data, Supplier<RoutingModule> fallback) {
        return new PrecomputedRouting(mode, data, fallback);
    }

    private PrecomputedRouting(String mode, PrecomputedRoutes data, Supplier<RoutingModule> factory) {
        this.mode = mode; this.data = data; this.factory = factory;
    }

    @Override public List<? extends PlanElement> calcRoute(RoutingRequest request) {
        var entry = data.find(mode, request);
        if (entry == null) return delegate().calcRoute(request);
        var leg = PopulationUtils.createLeg(mode);
        var route = RouteUtils.createGenericRouteImpl(request.getFromFacility().getLinkId(), request.getToFacility().getLinkId());
        route.setDistance(entry.distance); route.setTravelTime(entry.time);
        leg.setRoute(route); leg.setDepartureTime(request.getDepartureTime()); leg.setTravelTime(entry.time);
        leg.getAttributes().putAttribute(PrecomputedRoutes.PRECOMPUTED, true);
        return List.of(leg);
    }

    private RoutingModule delegate() {
        if (delegate == null) delegate = factory.get();
        return delegate;
    }
}
