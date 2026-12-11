package org.eqasim.switzerland.ch_cmdp.routing;

import org.matsim.core.config.ConfigGroup;
import org.matsim.core.config.ReflectiveConfigGroup;

/** Shared singleton-parameter-set handling for active-mode routing configuration. */
public abstract class ModeRoutingConfigGroup extends ReflectiveConfigGroup {
    protected ModeRoutingConfigGroup(String name) { super(name); }

    protected <T extends ConfigGroup> T parameters(String type, Class<T> expected) {
        if (getParameterSets(type).isEmpty()) addParameterSet(createParameterSet(type));
        return expected.cast(getParameterSets(type).iterator().next());
    }

    @Override public void addParameterSet(ConfigGroup set) {
        if (!createParameterSet(set.getName()).getClass().equals(set.getClass()))
            throw new IllegalArgumentException("Unexpected parameter-set class for " + set.getName());
        if (!getParameterSets(set.getName()).isEmpty())
            throw new IllegalArgumentException("Duplicate " + set.getName() + " parameter set in " + getName());
        super.addParameterSet(set);
    }

    public static final class Teleportation extends ReflectiveConfigGroup {
        public static final String TYPE = "teleportation";
        private double speed, distanceFactor;
        public Teleportation(double speed, double distanceFactor) {
            super(TYPE); this.speed = speed; this.distanceFactor = distanceFactor;
        }
        @StringGetter("speed_m_s") public double getSpeed() { return speed; }
        @StringSetter("speed_m_s") public void setSpeed(double value) { speed = positive(value, "speed_m_s"); }
        @StringGetter("distanceFactor") public double getDistanceFactor() { return distanceFactor; }
        @StringSetter("distanceFactor") public void setDistanceFactor(double value) { distanceFactor = positive(value, "distanceFactor"); }
        private static double positive(double value, String name) {
            if (!Double.isFinite(value) || value <= 0) throw new IllegalArgumentException(name + " must be finite and positive");
            return value;
        }
    }

    public static class File extends ReflectiveConfigGroup {
        public static final String TYPE = "precomputed";
        private String file = "";
        public File() { super(TYPE); }
        @StringGetter("file") public String getFile() { return file; }
        @StringSetter("file") public void setFile(String value) { file = value == null ? "" : value; }
        public void validate() {
            if (file.isBlank()) throw new IllegalArgumentException("Precomputed routing requires a file path");
        }
    }
}
