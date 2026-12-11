package org.eqasim.switzerland.ch_cmdp.routing.precomputed;

import org.eqasim.switzerland.ch_cmdp.routing.bike.BikeConfigGroup;
import org.eqasim.switzerland.ch_cmdp.routing.walk.WalkConfigGroup;
import org.matsim.core.config.Config;
import org.matsim.core.config.ConfigUtils;
import org.matsim.core.controler.AbstractModule;

/** Internal shared data bindings; strategy selection belongs to the walk and bike modules. */
public final class PrecomputedDataModule extends AbstractModule {
    public static boolean usesWalkFile(Config config) {
        return config.getModules().containsKey(WalkConfigGroup.GROUP_NAME)
                && ConfigUtils.addOrGetModule(config, WalkConfigGroup.class).isPrecomputed();
    }
    @Override public void install() {
        if (!usesWalkFile(getConfig()) && !BikeConfigGroup.usesFile(getConfig())) return;
        bind(PrecomputedRoutes.class).asEagerSingleton();
        bind(PrecomputedBikeRoutes.class);
    }
}
