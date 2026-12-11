package org.eqasim.switzerland.ch_cmdp.mode_choice.utilities.predictors;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.matsim.api.core.v01.Coord;
import org.matsim.core.utils.geometry.CoordinateTransformation;
import org.matsim.pt.transitSchedule.api.TransitSchedule;
import org.matsim.pt.transitSchedule.api.TransitStopFacility;

/**
 * The places of the stops of a schedule, for the stretches of the line subscriptions (LineSubscription): the place of a
 * stop is the smallest GTFS stop id among the stops of the same name (nameKey) linked by steps of at most PLACE_M (the
 * platforms of a station, the two sides of a road). A subscription then holds a station whatever the platform. As
 * stop_places in eqasim-switzerland (utils/gtfs_router/pricing.py), which computes them on the stops of the feed: the
 * distances as there, from the WGS84 positions, if the schedule can be located; else from its own coordinates (metres).
 *
 * Computed once per schedule, when first needed (only the persons with line subscriptions ask for them).
 */
public final class StopPlaces {
    private static final Logger LOG = LogManager.getLogger(StopPlaces.class);

    public static final double PLACE_M = 300.0;

    private static final Map<TransitSchedule, StopPlaces> BY_SCHEDULE = Collections.synchronizedMap(new WeakHashMap<>());

    private final Map<String, String> places;   // GTFS stop id -> its place, only for the stops not their own place

    StopPlaces(Map<String, String> places) {
        this.places = places;
    }

    /** The places of the stops of a schedule (toWgs84: its coordinates to WGS84, or null). */
    public static StopPlaces of(TransitSchedule schedule, CoordinateTransformation toWgs84) {
        synchronized (BY_SCHEDULE) {
            return BY_SCHEDULE.computeIfAbsent(schedule, s -> build(s, toWgs84));
        }
    }

    /** The place of a stop (its GTFS id, without the link of the schedule): the stop itself if it is its own place. */
    public String place(String stopId) {
        return places.getOrDefault(stopId, stopId);
    }

    /** A stop name as the line subscriptions write it (line_stop_key): without their separators, spaces collapsed. */
    public static String nameKey(String name) {
        String text = name == null ? "" : name.replace("|", "/").replace(";", ",");
        return String.join(" ", text.trim().split("\\s+"));
    }

    static StopPlaces build(TransitSchedule schedule, CoordinateTransformation toWgs84) {
        // the stops of the feed (a stop of the schedule mapped to several links is one stop), grouped by name
        Map<String, List<String>> byName = new HashMap<>();
        Map<String, double[]> xy = new LinkedHashMap<>();
        for (TransitStopFacility facility : schedule.getFacilities().values()) {
            String id = SwissPtRoutePredictor.feedStopId(facility.getId().toString());
            if (xy.containsKey(id)) {
                continue;
            }
            xy.put(id, position(facility.getCoord(), toWgs84));
            byName.computeIfAbsent(nameKey(facility.getName()), k -> new ArrayList<>()).add(id);
        }

        Map<String, String> places = new HashMap<>();
        for (List<String> members : byName.values()) {
            if (members.size() < 2) {
                continue;
            }
            int[] parent = new int[members.size()];
            for (int i = 0; i < parent.length; i++) {
                parent[i] = i;
            }
            for (int a = 0; a < members.size(); a++) {
                double[] p = xy.get(members.get(a));
                for (int b = a + 1; b < members.size(); b++) {
                    double[] q = xy.get(members.get(b));
                    if (Math.hypot(p[0] - q[0], p[1] - q[1]) <= PLACE_M) {
                        int ra = root(parent, a);
                        int rb = root(parent, b);
                        if (ra != rb) {
                            parent[Math.max(ra, rb)] = Math.min(ra, rb);
                        }
                    }
                }
            }
            Map<Integer, String> smallest = new HashMap<>();
            for (int i = 0; i < members.size(); i++) {
                smallest.merge(root(parent, i), members.get(i), (x, y) -> x.compareTo(y) <= 0 ? x : y);
            }
            for (int i = 0; i < members.size(); i++) {
                String place = smallest.get(root(parent, i));
                if (!place.equals(members.get(i))) {
                    places.put(members.get(i), place);
                }
            }
        }
        LOG.info("Stop places of the line subscriptions: {} stops, {} in a place of another stop", xy.size(), places.size());
        return new StopPlaces(places);
    }

    /** Metres: from WGS84 as stop_places (equirectangular at 46.5°), else the coordinates themselves. */
    private static double[] position(Coord coord, CoordinateTransformation toWgs84) {
        if (toWgs84 == null) {
            return new double[] { coord.getX(), coord.getY() };
        }
        Coord wgs = toWgs84.transform(coord);
        return new double[] { wgs.getX() * 111_320 * Math.cos(Math.toRadians(46.5)), wgs.getY() * 110_540 };
    }

    private static int root(int[] parent, int i) {
        while (parent[i] != i) {
            parent[i] = parent[parent[i]];
            i = parent[i];
        }
        return i;
    }
}
