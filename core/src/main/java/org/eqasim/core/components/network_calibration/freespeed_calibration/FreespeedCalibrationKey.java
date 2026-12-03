package org.eqasim.core.components.network_calibration.freespeed_calibration;

import java.util.Objects;

public final class FreespeedCalibrationKey {
    private final int category;
    private final String municipalityType;
    private final int specialRegion;
    private final String regionName;

    public FreespeedCalibrationKey(int category, String municipalityType, int specialRegion) {
        this.category = category;
        this.municipalityType = municipalityType == null ? "unknown" : municipalityType;
        this.specialRegion = Math.max(0, specialRegion);
        this.regionName = specialRegion == 0 ? "global" : "legacy_" + specialRegion;
    }

    public int getCategory() {
        return category;
    }

    public String getMunicipalityType() {
        return municipalityType;
    }

    public int getSpecialRegion() {
        return specialRegion;
    }

    public FreespeedCalibrationKey(int category, String regionName) {
        this.category = category;
        this.specialRegion = 0;
        this.regionName = java.util.Objects.requireNonNull(regionName);
        this.municipalityType = "";
    }
    public String getRegionName() { return regionName; }
    public String getRoadName() { return org.eqasim.core.components.network_calibration.RegionTable.road(category); }

    @Override
    public boolean equals(Object other) {
        if (this == other) {
            return true;
        }
        if (!(other instanceof FreespeedCalibrationKey that)) {
            return false;
        }
        return category == that.category
                && regionName.equals(that.regionName)
                && municipalityType.equals(that.municipalityType);
    }

    @Override
    public int hashCode() {
        return Objects.hash(category, municipalityType, regionName);
    }

    @Override
    public String toString() {
        return getRoadName() + "_" + regionName;
    }
}
