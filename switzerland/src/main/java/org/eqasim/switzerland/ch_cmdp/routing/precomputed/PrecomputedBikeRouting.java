package org.eqasim.switzerland.ch_cmdp.routing.precomputed;

import java.util.List;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Function;
import java.util.function.Supplier;
import org.matsim.api.core.v01.network.Link;
import org.matsim.api.core.v01.network.Node;
import org.matsim.api.core.v01.population.*;
import org.matsim.core.population.routes.NetworkRoute;
import org.matsim.core.router.*;
import org.matsim.core.router.util.LeastCostPathCalculator;
import org.matsim.core.router.util.LeastCostPathCalculatorFactory;
import org.matsim.vehicles.Vehicle;

/** Worker-private request context; only compact network paths are shared between workers. */
final class PrecomputedBikeRouting implements RoutingModule {
    private final PrecomputedRoutes data;
    private final RoutingModule router;
    private PrecomputedRoutes.Entry current;

    PrecomputedBikeRouting(PrecomputedRoutes data, ConcurrentHashMap<PrecomputedRoutes.Entry, CachedBikePath> paths,
            Function<LeastCostPathCalculatorFactory, RoutingModule> build, LeastCostPathCalculatorFactory factory) {
        this.data = data;
        router = build.apply((network, costs, times) -> new LeastCostPathCalculator() {
            private LeastCostPathCalculator delegate;

            private LeastCostPathCalculator delegate() {
                if (delegate == null) delegate = factory.createPathCalculator(network, costs, times);
                return delegate;
            }

            private Path route(int from, int to, boolean linkQuery, Node fromNode, Supplier<Path> calculate) {
                if (current == null) return calculate.get();
                var cached = paths.get(current);
                if (cached == null || !cached.matches(from, to, linkQuery)) {
                    cached = paths.compute(current, (entry, existing) -> {
                        if (existing != null && existing.matches(from, to, linkQuery)) return existing;
                        Path path = calculate.get();
                        return path == null ? null : new CachedBikePath(from, to, linkQuery, path);
                    });
                }
                return cached == null ? null : cached.restore(network, fromNode);
            }

            @Override public Path calcLeastCostPath(Node from, Node to, double time, Person person, Vehicle vehicle) {
                return route(from.getId().index(), to.getId().index(), false, from,
                        () -> delegate().calcLeastCostPath(from, to, time, person, vehicle));
            }

            @Override public Path calcLeastCostPath(Link from, Link to, double time, Person person, Vehicle vehicle) {
                return route(from.getId().index(), to.getId().index(), true, from.getToNode(),
                        () -> delegate().calcLeastCostPath(from, to, time, person, vehicle));
            }
        });
    }

    @Override public List<? extends PlanElement> calcRoute(RoutingRequest request) {
        current = data.find("bike", request);
        try {
            var result = router.calcRoute(request);
            if (current != null && result != null) applyMetrics(result, request, current);
            return result;
        } finally {
            current = null;
        }
    }

    /** Keep freshly computed access/egress intact and assign the remaining imported totals to the bike leg. */
    private static void applyMetrics(List<? extends PlanElement> elements, RoutingRequest request, PrecomputedRoutes.Entry entry) {
        Leg bike = null;
        double accessTime = 0, accessDistance = 0;
        for (var element : elements) {
            if (element instanceof Leg leg) {
                if (leg.getMode().equals("bike")) {
                    if (bike != null || !(leg.getRoute() instanceof NetworkRoute))
                        throw new IllegalStateException("Expected exactly one network-bike leg");
                    bike = leg;
                } else {
                    accessTime += leg.getTravelTime().seconds();
                    accessDistance += leg.getRoute().getDistance();
                }
            } else if (element instanceof Activity activity && activity.getMaximumDuration().orElse(0) != 0) {
                throw new IllegalStateException("Precomputed bike routes require zero-duration interaction activities");
            }
        }
        if (bike == null || !Double.isFinite(accessTime) || !Double.isFinite(accessDistance) || accessTime < 0 || accessDistance < 0)
            throw new IllegalStateException("Expected a bike leg with finite nonnegative access metrics");
        double time = Math.max(0, entry.time - accessTime);
        bike.setTravelTime(time); bike.getRoute().setTravelTime(time);
        bike.getRoute().setDistance(Math.max(0, entry.distance - accessDistance));
        bike.getAttributes().putAttribute(PrecomputedRoutes.PRECOMPUTED, true);
        double now = request.getDepartureTime();
        for (var element : elements) {
            if (element instanceof Leg leg) {
                leg.setDepartureTime(now); now += leg.getTravelTime().seconds();
            }
        }
    }
}
