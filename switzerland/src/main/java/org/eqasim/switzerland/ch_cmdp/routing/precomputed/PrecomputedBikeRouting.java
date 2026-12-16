package org.eqasim.switzerland.ch_cmdp.routing.precomputed;

import java.util.List;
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
    private int row = -1;
    private CachedBikePath deferred;

    PrecomputedBikeRouting(PrecomputedRoutes data, PrecomputedBikeRoutes.Paths paths,
            Function<LeastCostPathCalculatorFactory, RoutingModule> build, LeastCostPathCalculatorFactory factory) {
        this.data = data;
        router = build.apply((network, costs, times) -> new LeastCostPathCalculator() {
            private LeastCostPathCalculator delegate;

            private LeastCostPathCalculator delegate() {
                if (delegate == null) delegate = factory.createPathCalculator(network, costs, times);
                return delegate;
            }

            private Path route(int from, int to, boolean linkQuery, Supplier<Path> calculate) {
                if (row < 0) return calculate.get();
                var cached = paths.rows.get(row);
                if (cached == null || !cached.matches(from, to, linkQuery)) {
                    synchronized (paths.lock(row)) {
                        cached = paths.rows.get(row);
                        if (cached == null || !cached.matches(from, to, linkQuery)) {
                            Path path = calculate.get();
                            paths.rows.set(row, path == null ? null : new CachedBikePath(from, to, linkQuery, path));
                            return path;
                        }
                    }
                }
                // Both MATSim 2026 network modules construct the vehicle leg and optional access/egress.
                // Defer intermediate IDs until that leg exists, so MATSim never traverses them for distance.
                deferred = cached;
                return new Path(List.of(), List.of(), data.bikeTime(row), 0);
            }

            @Override public Path calcLeastCostPath(Node from, Node to, double time, Person person, Vehicle vehicle) {
                return route(from.getId().index(), to.getId().index(), false,
                        () -> delegate().calcLeastCostPath(from, to, time, person, vehicle));
            }

            @Override public Path calcLeastCostPath(Link from, Link to, double time, Person person, Vehicle vehicle) {
                return route(from.getId().index(), to.getId().index(), true,
                        () -> delegate().calcLeastCostPath(from, to, time, person, vehicle));
            }
        });
    }

    @Override public List<? extends PlanElement> calcRoute(RoutingRequest request) {
        row = data.find("bike", request);
        try {
            var result = router.calcRoute(request);
            if (result != null) applyMetrics(result, request);
            return result;
        } finally {
            deferred = null;
            row = -1;
        }
    }

    /** Assign CSV metrics directly to the bike leg; access/egress retain their independently computed metrics. */
    private void applyMetrics(List<? extends PlanElement> elements, RoutingRequest request) {
        Leg bike = null;
        for (var element : elements) {
            if (element instanceof Leg leg) {
                if (leg.getMode().equals("bike")) {
                    if (bike != null || !(leg.getRoute() instanceof NetworkRoute))
                        throw new IllegalStateException("Expected exactly one network-bike leg");
                    bike = leg;
                }
            } else if (element instanceof Activity activity && activity.getMaximumDuration().orElse(0) != 0) {
                throw new IllegalStateException("Precomputed bike routes require zero-duration interaction activities");
            }
        }
        if (bike == null) throw new IllegalStateException("Expected one network-bike leg");
        if (deferred != null) deferred.apply((NetworkRoute) bike.getRoute());
        data.apply(bike, row, request);
        double now = request.getDepartureTime();
        for (var element : elements) {
            if (element instanceof Leg leg) {
                leg.setDepartureTime(now); now += leg.getTravelTime().seconds();
            }
        }
    }
}
