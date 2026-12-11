package org.eqasim.switzerland.ch_cmdp.routing.bike;

import org.eqasim.switzerland.ch_cmdp.routing.ModeRoutingConfigGroup;
import org.matsim.core.config.Config;
import org.matsim.core.config.ConfigGroup;
import org.matsim.core.config.ConfigUtils;

/** Baseline bicycle choice. Engine adaptations may temporarily teleport a network-routed baseline. */
public final class BikeConfigGroup extends ModeRoutingConfigGroup {
    public static final String GROUP_NAME = "swissCycling";
    public enum Type { network, teleportation, precomputed }
    private Type type = Type.teleportation;
    public BikeConfigGroup() { super(GROUP_NAME); }
    @StringGetter("type") public Type getType() { return type; }
    @StringSetter("type") public void setType(Type value) { type = java.util.Objects.requireNonNull(value); }
    public Teleportation getTeleportation() { return parameters(Teleportation.TYPE, Teleportation.class); }
    public Precomputed getPrecomputed() { return parameters(File.TYPE, Precomputed.class); }
    public boolean isPrecomputed() { return type == Type.precomputed; }
    public boolean isNetwork() { return type == Type.network || isPrecomputed() && getPrecomputed().isRouted(); }

    public static boolean usesFile(Config config) {
        return config.getModules().containsKey(GROUP_NAME)
                && ConfigUtils.addOrGetModule(config, BikeConfigGroup.class).isPrecomputed();
    }

    @Override public ConfigGroup createParameterSet(String name) {
        return switch (name) {
            case File.TYPE -> new Precomputed();
            case Teleportation.TYPE -> new Teleportation(4.0, 1.4);
            default -> throw new IllegalArgumentException("Unknown cycling parameter set: " + name);
        };
    }

    public static final class Precomputed extends File {
        private boolean routed;
        @StringGetter("routed") public boolean isRouted() { return routed; }
        @StringSetter("routed") public void setRouted(boolean value) { routed = value; }
    }
}
