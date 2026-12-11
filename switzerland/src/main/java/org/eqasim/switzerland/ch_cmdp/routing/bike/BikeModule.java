package org.eqasim.switzerland.ch_cmdp.routing.bike;

import com.google.inject.Inject;
import com.google.inject.Injector;
import com.google.inject.Provider;
import org.eqasim.switzerland.ch_cmdp.routing.precomputed.*;
import org.matsim.api.core.v01.Scenario;
import org.matsim.core.config.ConfigUtils;
import org.matsim.core.controler.AbstractModule;
import org.matsim.core.router.*;

/** Owns bicycle routing. Runtime MATSim modes decide whether the selected strategy needs a network path. */
public final class BikeModule extends AbstractModule {
    @Override public void install() {
        if (!getConfig().getModules().containsKey(BikeConfigGroup.GROUP_NAME)) return;
        var settings = ConfigUtils.addOrGetModule(getConfig(), BikeConfigGroup.class);
        if (settings.isPrecomputed()) settings.getPrecomputed().validate();
        addRoutingModuleBinding("bike").toProvider(BikeProvider.class);
    }

    static final class BikeProvider implements Provider<RoutingModule> {
        @Inject Scenario scenario;
        @Inject Injector injector;
        @Override public RoutingModule get() {
            var settings = ConfigUtils.addOrGetModule(scenario.getConfig(), BikeConfigGroup.class);
            boolean network = scenario.getConfig().routing().getNetworkModes().contains("bike");
            java.util.function.Supplier<RoutingModule> delegate = () -> {
                if (network) {
                    var provider = new NetworkRoutingProvider("bike"); injector.injectMembers(provider); return provider.get();
                }
                return DefaultRoutingModules.createTeleportationRouter("bike", scenario,
                        scenario.getConfig().routing().getOrCreateModeRoutingParams("bike"));
            };
            if (!settings.isPrecomputed()) return delegate.get();
            return network ? injector.getInstance(PrecomputedBikeRoutes.class).wrap(delegate)
                    : PrecomputedRouting.teleportation("bike", injector.getInstance(PrecomputedRoutes.class), delegate);
        }
    }
}
