package org.eqasim.switzerland.ch_cmdp.routing.precomputed;

import com.google.inject.Inject;
import com.google.inject.Singleton;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Function;
import org.matsim.core.router.RoutingModule;
import org.matsim.core.router.util.LeastCostPathCalculatorFactory;

/** Share paths across routing workers on one network; use a fresh instance after restoring a DSim bike layer. */
@Singleton
public final class PrecomputedBikeRoutes {
    private final PrecomputedRoutes data;
    private final ConcurrentHashMap<PrecomputedRoutes.Entry, CachedBikePath> paths = new ConcurrentHashMap<>();

    @Inject public PrecomputedBikeRoutes(PrecomputedRoutes data) { this.data = data; }

    /** Cache only the path search; MATSim still constructs the complete itinerary on every request. */
    public RoutingModule wrap(Function<LeastCostPathCalculatorFactory, RoutingModule> router,
            LeastCostPathCalculatorFactory factory) {
        return new PrecomputedBikeRouting(data, paths, router, factory);
    }
}
