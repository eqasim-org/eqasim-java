package org.eqasim.switzerland.ch_cmdp.routing.precomputed;

import java.util.List;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;
import org.matsim.api.core.v01.population.PlanElement;
import org.matsim.core.population.PopulationUtils;
import org.matsim.core.population.routes.RouteUtils;
import org.matsim.core.router.RoutingModule;
import org.matsim.core.router.RoutingRequest;

/** Thread-confined router facade over shared metrics and a shared, run-local network-bike path cache. */
public final class PrecomputedRouting implements RoutingModule {
    private final String mode;
    private final boolean networkBike;
    private final PrecomputedRoutes data;
    private final ConcurrentHashMap<PrecomputedRoutes.Entry, BikeRouteTemplate> paths;
    private final Supplier<RoutingModule> factory;
    private RoutingModule delegate;

    public static RoutingModule teleportation(String mode, PrecomputedRoutes data, Supplier<RoutingModule> fallback) {
        return new PrecomputedRouting(mode, false, data, null, fallback);
    }

    PrecomputedRouting(String mode, boolean networkBike, PrecomputedRoutes data,
            ConcurrentHashMap<PrecomputedRoutes.Entry, BikeRouteTemplate> paths, Supplier<RoutingModule> factory) {
        this.mode = mode; this.networkBike = networkBike; this.data = data; this.paths = paths; this.factory = factory;
    }

    @Override public List<? extends PlanElement> calcRoute(RoutingRequest request) {
        var entry = data.find(mode, request);
        if (entry == null) return delegate().calcRoute(request);
        if (networkBike) {
            var template = paths.computeIfAbsent(entry, ignored -> new BikeRouteTemplate(delegate().calcRoute(request)));
            return template.restore(request, entry);
        }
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
