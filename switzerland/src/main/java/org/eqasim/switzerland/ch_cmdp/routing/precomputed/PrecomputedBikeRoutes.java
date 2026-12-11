package org.eqasim.switzerland.ch_cmdp.routing.precomputed;

import com.google.inject.Inject;
import com.google.inject.Singleton;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;
import org.matsim.core.router.RoutingModule;

/** Share paths across routing workers on one network; use a fresh instance after restoring a DSim bike layer. */
@Singleton
public final class PrecomputedBikeRoutes {
    private final PrecomputedRoutes data;
    private final ConcurrentHashMap<PrecomputedRoutes.Entry, BikeRouteTemplate> paths = new ConcurrentHashMap<>();

    @Inject public PrecomputedBikeRoutes(PrecomputedRoutes data) { this.data = data; }

    public RoutingModule wrap(Supplier<RoutingModule> delegate) {
        return new PrecomputedRouting("bike", true, data, paths, delegate);
    }
}
