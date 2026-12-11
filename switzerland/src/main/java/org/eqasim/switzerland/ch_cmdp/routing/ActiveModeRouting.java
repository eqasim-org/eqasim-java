package org.eqasim.switzerland.ch_cmdp.routing;

import java.util.LinkedHashSet;
import org.eqasim.switzerland.ch_cmdp.routing.bike.BikeConfigGroup;
import org.eqasim.switzerland.ch_cmdp.routing.walk.WalkConfigGroup;
import org.matsim.core.config.Config;
import org.matsim.core.config.ConfigUtils;
import org.matsim.core.config.groups.QSimConfigGroup;

/** Applies baseline mode choices before engine adaptations; never reapplied to a live adapted controller. */
public final class ActiveModeRouting {
    private ActiveModeRouting() { }

    public static void prepareConfig(Config config) {
        if (config.getModules().containsKey("swissPrecomputedRouting"))
            throw new IllegalArgumentException("Replace swissPrecomputedRouting with swissWalking/swissCycling type=precomputed and their precomputed parameter sets");
        if (config.getModules().containsKey(WalkConfigGroup.GROUP_NAME)) {
            var walk = ConfigUtils.addOrGetModule(config, WalkConfigGroup.class);
            if (walk.isPrecomputed()) walk.getPrecomputed().validate();
            teleportationParameters(config, "walk", walk.getTeleportation());
        }
        // Older scenarios without swissCycling retain their existing MATSim routing/simulation modes.
        if (!config.getModules().containsKey(BikeConfigGroup.GROUP_NAME)) return;
        var bike = ConfigUtils.addOrGetModule(config, BikeConfigGroup.class);
        if (bike.isPrecomputed()) bike.getPrecomputed().validate();
        if (bike.isNetwork()) networkBike(config);
        else teleportBike(config);
    }

    /** A network bike baseline needs QSim seepage; DSim may override it temporarily afterwards. */
    private static void networkBike(Config config) {
        var modes = new LinkedHashSet<>(config.routing().getNetworkModes()); modes.add("bike");
        config.routing().setNetworkModes(modes); config.routing().removeTeleportedModeParams("bike");
        modes = new LinkedHashSet<>(config.qsim().getMainModes()); modes.add("bike"); config.qsim().setMainModes(modes);
        modes = new LinkedHashSet<>(config.qsim().getSeepModes()); modes.add("bike"); config.qsim().setSeepModes(modes);
        config.qsim().setLinkDynamics(QSimConfigGroup.LinkDynamics.SeepageQ);
        config.qsim().setSeepModeStorageFree(true);
    }

    /** Switch only bicycle simulation/routing to teleportation, retaining other modes and their parameters. */
    public static void teleportBike(Config config) {
        var modes = new LinkedHashSet<>(config.routing().getNetworkModes()); modes.remove("bike"); config.routing().setNetworkModes(modes);
        modes = new LinkedHashSet<>(config.qsim().getMainModes()); modes.remove("bike"); config.qsim().setMainModes(modes);
        modes = new LinkedHashSet<>(config.travelTimeCalculator().getAnalyzedModes()); modes.remove("bike"); config.travelTimeCalculator().setAnalyzedModes(modes);
        modes = new LinkedHashSet<>(config.qsim().getSeepModes()); modes.remove("bike"); config.qsim().setSeepModes(modes);
        if (modes.isEmpty() && config.qsim().getLinkDynamics() == QSimConfigGroup.LinkDynamics.SeepageQ)
            config.qsim().setLinkDynamics(QSimConfigGroup.LinkDynamics.FIFO);
        teleportationParameters(config, "bike", bikeTeleportation(config));
    }

    public static ModeRoutingConfigGroup.Teleportation bikeTeleportation(Config config) {
        return config.getModules().containsKey(BikeConfigGroup.GROUP_NAME)
                ? ConfigUtils.addOrGetModule(config, BikeConfigGroup.class).getTeleportation()
                : new ModeRoutingConfigGroup.Teleportation(4.0, 1.4);
    }

    /** Materialize explicit routing parameters without MATSim dropping default parameters for other modes. */
    public static void teleportationParameters(Config config, String mode, ModeRoutingConfigGroup.Teleportation values) {
        var params = config.routing().getTeleportedModeParams();
        var selected = params.remove(mode);
        config.routing().clearTeleportedModeParams(); params.values().forEach(config.routing()::addTeleportedModeParams);
        if (selected == null) selected = new org.matsim.core.config.groups.RoutingConfigGroup.TeleportedModeParams(mode);
        // Preserve unrelated options such as personSpeedAttribute while replacing the selected speed model.
        selected.setTeleportedModeFreespeedFactor(null);
        selected.setTeleportedModeSpeed(values.getSpeed()); selected.setBeelineDistanceFactor(values.getDistanceFactor());
        config.routing().addTeleportedModeParams(selected);
    }
}
