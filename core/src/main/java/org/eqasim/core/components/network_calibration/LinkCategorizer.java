package org.eqasim.core.components.network_calibration;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.matsim.api.core.v01.Id;
import org.matsim.api.core.v01.IdMap;
import org.matsim.api.core.v01.network.Link;
import org.matsim.api.core.v01.network.Network;
import org.eqasim.core.components.network_calibration.cost_calibration.PenaltyGroupKey;
import org.eqasim.core.components.network_calibration.freespeed_calibration.FreespeedCalibrationKey;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Categorizes links by road type and location. Freespeed groups capture the input
 * network before factor application. Both memberships remain fixed.
 */
public class LinkCategorizer {
    private static final Logger logger = LogManager.getLogger(LinkCategorizer.class);

    public static final Set<String> CATEGORY_1_HIGHWAY_TYPES = Set.of(
                                    "motorway", "motorway_link", "trunk", "trunk_link");
    public static final Set<String> CATEGORY_2_HIGHWAY_TYPES = Set.of(
                                    "primary", "primary_link");
    public static final Set<String> CATEGORY_3_HIGHWAY_TYPES = Set.of(
                                    "secondary", "secondary_link");
    public static final Set<String> CATEGORY_4_HIGHWAY_TYPES = Set.of(
                                    "tertiary", "tertiary_link");
    public static final Set<String> CATEGORY_5_HIGHWAY_TYPES = Set.of(
                                    "residential", "unclassified", "living_street", "service", "track");
    public static final int UNKNOWN_CATEGORY = 0;

    private final IdMap<Link, FreespeedCalibrationKey> freespeedKeys = new IdMap<>(Link.class);
    private final double categoryFivePromotionLaneThreshold;
    private final double categoryFivePromotionSpeedThreshold;

    /**
     * Constructs immutable road/region groups and releases spatial lookup data.
     * @param config Network Calibration Config group.
     */
    private final IdMap<Link, PenaltyGroupKey> fixedPenaltyKeys = new IdMap<>(Link.class);
    public LinkCategorizer(Network network, NetworkCalibrationConfigGroup config) {
        categoryFivePromotionLaneThreshold = config.getCategoryFivePromotionLaneThreshold();
        categoryFivePromotionSpeedThreshold = config.getCategoryFivePromotionSpeedThreshold() / 3.6;
        var cost=config.getCostCalibrationConfigGroup(); var speed=config.getFreeSpeedCalibrationConfigGroup();
        if(config.isLinkPenaltyActivated()) cost.loadRegions(network, networkCrs(config));
        if(config.isFreeSpeedFactorActivated()) speed.loadRegions(network, networkCrs(config));
        Map<PenaltyGroupKey,PenaltyGroupKey> penalties=new HashMap<>();
        Map<FreespeedCalibrationKey,FreespeedCalibrationKey> factors=new HashMap<>();
        for(Link link:network.getLinks().values()) {
            int category=getBaseCategory(link);
            if(category==UNKNOWN_CATEGORY) continue;
            var factor=new FreespeedCalibrationKey(category,speed.getRegions().region(link));
            freespeedKeys.put(link.getId(),factors.computeIfAbsent(factor,k->k));
            if(!isOutsideLink(link)) {
                var penalty=new PenaltyGroupKey(category,cost.getRegions().region(link));
                fixedPenaltyKeys.put(link.getId(),penalties.computeIfAbsent(penalty,k->k));
            }
        }
        cost.getRegions().releaseAssignments(); speed.getRegions().releaseAssignments();

    }
    private String networkCrs(NetworkCalibrationConfigGroup config) { return config.getRegionCoordinateSystem(); }
    public PenaltyGroupKey getPenaltyGroupKey(Link link) { return fixedPenaltyKeys.get(link.getId()); }
    public FreespeedCalibrationKey getFreespeedCalibrationKey(Link link) { return freespeedKeys.get(link.getId()); }
    public int getPenaltiesSpecialRegionId(Link link) { return 0; }
    public int getFreespeedSpecialRegionId(Link link) { return 0; }

    /**
     * Osm Categories
     */

    public int getBaseCategory(Link link) {
        if (isCarLink(link)) {
            Object osmHighway = link.getAttributes().getAttribute("osm:way:highway");
            if (osmHighway != null) {
                return getBaseCategoryFromOsmHighway(osmHighway.toString(), link);
            }
        }
        return UNKNOWN_CATEGORY;
    }

    private int getBaseCategoryFromOsmHighway(String osmHighway, Link link) {
        int baseCategory;
        if (CATEGORY_1_HIGHWAY_TYPES.contains(osmHighway)) {
            baseCategory = 1;
        } else if (CATEGORY_2_HIGHWAY_TYPES.contains(osmHighway)) {
            baseCategory = 2;
        } else if (CATEGORY_3_HIGHWAY_TYPES.contains(osmHighway)) {
            baseCategory = 3;
        } else if (CATEGORY_4_HIGHWAY_TYPES.contains(osmHighway)) {
            baseCategory = 4;
        } else if (CATEGORY_5_HIGHWAY_TYPES.contains(osmHighway)) {
            if (link.getNumberOfLanes() > categoryFivePromotionLaneThreshold
                    || link.getFreespeed() > categoryFivePromotionSpeedThreshold) {
                baseCategory = 4; // treat as tertiary if more than 1 lane or freespeed > 45 km/h
            } else {
                baseCategory = 5;
            }
        } else {
            return UNKNOWN_CATEGORY; // unknown category
        }
        return baseCategory;
    }

    /**
    * helper methods
    */

    public String getMunicipalityType(Link link) {
        Object municipalityTypeObj = link.getAttributes().getAttribute("municipalityType");
        if (municipalityTypeObj instanceof String municipalityType) {
            String normalized = municipalityType.trim().toLowerCase();
            if (!normalized.isEmpty()) {
                return normalized;
            }
        }
        return "unknown";
    }

    public boolean isOutsideLink(Link link) {
        return getMunicipalityType(link).equals("outside");
    }

    public boolean isCarLink(Link link) {
        return link.getAllowedModes().contains("car");
    }

    public boolean isUrbanLink(Link link) {
        String municipalityType = getMunicipalityType(link);
        return municipalityType.equalsIgnoreCase("urban") || municipalityType.equalsIgnoreCase("urbancore");
    }
}
