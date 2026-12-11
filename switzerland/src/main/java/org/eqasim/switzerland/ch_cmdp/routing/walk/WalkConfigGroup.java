package org.eqasim.switzerland.ch_cmdp.routing.walk;

import org.eqasim.switzerland.ch_cmdp.routing.ModeRoutingConfigGroup;
import org.matsim.core.config.ConfigGroup;

/** Walking strategy and its dedicated parameters; walking is always teleported. */
public final class WalkConfigGroup extends ModeRoutingConfigGroup {
    public static final String GROUP_NAME = "swissWalking";
    public enum Type { mobis, teleportation, precomputed }
    private Type type = Type.mobis;
    public WalkConfigGroup() { super(GROUP_NAME); }
    @StringGetter("type") public Type getType() { return type; }
    @StringSetter("type") public void setType(Type value) { type = java.util.Objects.requireNonNull(value); }
    public Mobis getMobis() { return parameters("mobis", Mobis.class); }
    public File getPrecomputed() { return parameters(File.TYPE, File.class); }
    public Teleportation getTeleportation() { return parameters(Teleportation.TYPE, Teleportation.class); }
    public boolean isPrecomputed() { return type == Type.precomputed; }

    @Override public ConfigGroup createParameterSet(String name) {
        return switch (name) {
            case "mobis" -> new Mobis();
            case File.TYPE -> new File();
            case Teleportation.TYPE -> new Teleportation(1.3, 1.3);
            default -> throw new IllegalArgumentException("Unknown walking parameter set: " + name);
        };
    }

    // Old walking configs remain readable; newly written configs contain only type and parameter sets.
    public String getModel() { return type.name(); }
    public void setModel(String value) { setType(Type.valueOf(value)); }
    public double getV0MetersPerSecond() { return getMobis().getV0MetersPerSecond(); }
    public void setV0MetersPerSecond(double value) { getMobis().setV0MetersPerSecond(value); }
    public double getK() { return getMobis().getK(); }
    public void setK(double value) { getMobis().setK(value); }
    public double getUphillPenalty() { return getMobis().getUphillPenalty(); }
    public void setUphillPenalty(double value) { getMobis().setUphillPenalty(value); }
    public double getFlatGrade() { return getMobis().getFlatGrade(); }
    public void setFlatGrade(double value) { getMobis().setFlatGrade(value); }
    public double getDetourFactor() { return getMobis().getDetourFactor(); }
    public void setDetourFactor(double value) { getMobis().setDetourFactor(value); }

    @Override public void handleAddUnknownParam(String name, String value) {
        switch (name) {
            case "model" -> setModel(value);
            case "v0_m_s", "k", "uphill_penalty", "flat_grade", "detour_factor" -> getMobis().addParam(name, value);
            default -> super.handleAddUnknownParam(name, value);
        }
    }

    public static final class Mobis extends org.matsim.core.config.ReflectiveConfigGroup {
        public Mobis() { super("mobis"); }
        private double v0MetersPerSecond = MobisWalkTravelTime.DEFAULT_V0_M_S;
        private double k = MobisWalkTravelTime.DEFAULT_K;
        private double uphillPenalty = MobisWalkTravelTime.DEFAULT_UPHILL_PENALTY;
        private double flatGrade = MobisWalkTravelTime.DEFAULT_FLAT_GRADE;
        private double detourFactor = MobisWalkTravelTime.DEFAULT_DETOUR_FACTOR;

        @StringGetter("v0_m_s") public double getV0MetersPerSecond() { return v0MetersPerSecond; }
        @StringSetter("v0_m_s") public void setV0MetersPerSecond(double value) {
            if (!Double.isFinite(value) || value <= 0) throw new IllegalArgumentException("v0_m_s must be finite and positive");
            v0MetersPerSecond = value;
        }
        @StringGetter("k") public double getK() { return k; }
        @StringSetter("k") public void setK(double value) { k = nonnegative("k", value); }
        @StringGetter("uphill_penalty") public double getUphillPenalty() { return uphillPenalty; }
        @StringSetter("uphill_penalty") public void setUphillPenalty(double value) { uphillPenalty = nonnegative("uphill_penalty", value); }
        @StringGetter("flat_grade") public double getFlatGrade() { return flatGrade; }
        @StringSetter("flat_grade") public void setFlatGrade(double value) { flatGrade = nonnegative("flat_grade", value); }
        @StringGetter("detour_factor") public double getDetourFactor() { return detourFactor; }
        @StringSetter("detour_factor") public void setDetourFactor(double value) {
            if (!Double.isFinite(value) || value < 1) throw new IllegalArgumentException("detour_factor must be finite and at least 1");
            detourFactor = value;
        }

        private static double nonnegative(String name, double value) {
            if (!Double.isFinite(value) || value < 0) throw new IllegalArgumentException(name + " must be finite and nonnegative");
            return value;
        }

    }
}
