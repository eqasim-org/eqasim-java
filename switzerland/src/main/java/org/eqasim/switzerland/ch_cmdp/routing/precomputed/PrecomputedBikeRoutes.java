package org.eqasim.switzerland.ch_cmdp.routing.precomputed;

import com.google.inject.Inject;
import com.google.inject.Singleton;
import java.util.Arrays;
import java.util.concurrent.atomic.AtomicReferenceArray;
import java.util.function.Function;
import org.matsim.core.router.RoutingModule;
import org.matsim.core.router.util.LeastCostPathCalculatorFactory;

/** One cache per network. DSim teleportation never requests a network router or allocates cache slots. */
@Singleton
public final class PrecomputedBikeRoutes {
    private final PrecomputedRoutes data;
    private Paths paths;

    @Inject public PrecomputedBikeRoutes(PrecomputedRoutes data) { this.data = data; }

    public RoutingModule wrap(Function<LeastCostPathCalculatorFactory, RoutingModule> router,
            LeastCostPathCalculatorFactory factory) {
        return new PrecomputedBikeRouting(data, paths(), router, factory);
    }

    private synchronized Paths paths() {
        if (paths == null) paths = new Paths(data.bikeCount());
        return paths;
    }

    /** Indexed reads require no locking. Only first searches and endpoint changes acquire a stripe. */
    static final class Paths {
        final AtomicReferenceArray<CachedBikePath> rows;
        private final Object[] locks = new Object[1024];

        Paths(int size) {
            rows = new AtomicReferenceArray<>(size);
            Arrays.setAll(locks, i -> new Object());
        }

        Object lock(int row) { return locks[row & (locks.length - 1)]; }
    }
}
