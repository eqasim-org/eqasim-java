package org.eqasim.switzerland.ch_cmdp.utils.pt;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.matsim.api.core.v01.Id;
import org.matsim.pt.transitSchedule.api.Departure;
import org.matsim.pt.transitSchedule.api.TransitLine;
import org.matsim.pt.transitSchedule.api.TransitRoute;
import org.matsim.pt.transitSchedule.api.TransitRouteStop;
import org.matsim.pt.transitSchedule.api.TransitSchedule;
import org.matsim.vehicles.Vehicle;

public class TransitTripInfo {
    public final String lineId;
    public final String lineName;
    public final String routeId;
    public final String departureId;
    public final String routeDirection;
    public final String routeMainDirection;

    public TransitTripInfo(String lineId, String lineName, String routeId, String departureId, String routeDirection, String routeMainDirection) {
        this.lineId = lineId;
        this.routeId = routeId;
        this.departureId = departureId;
        this.lineName = lineName;
        this.routeDirection = routeDirection;
        this.routeMainDirection = routeMainDirection;
    }

    @SuppressWarnings("null")
    public static List<String> findLineRouteInfo(TransitLine line, TransitRoute route ){
        // Identify direction (H vs R)
        String routeId      = route.getId().toString();
        char routeDirection = routeId.charAt(routeId.length() - 1);
        String routeDirectionStops = "";

        // Get all routes for the line
        Map<Id<TransitRoute>, TransitRoute> lineRoutes = line.getRoutes();
        
        // Dictionary storing the frequency of each route
        Map<String, Integer> directionFrequency = new HashMap<>();

        for (TransitRoute currentRoute : lineRoutes.values()){
            String currentRouteId = currentRoute.getId().toString();

            if (currentRouteId.charAt(currentRouteId.length()-1) == routeDirection){
                List<TransitRouteStop> stops = new ArrayList<>(currentRoute.getStops());
                if (stops.isEmpty()) continue;

                String firstStop = stops.get(0).getStopFacility().getName();
                String lastStop  = stops.get(stops.size()-1).getStopFacility().getName();

                String key = firstStop + "->" + lastStop;
                directionFrequency.merge(key, 1, Integer::sum);

                if (currentRouteId.equals(routeId)){
                    routeDirectionStops = key;
                }
            }
        }

        // Most frequent direction
        String mostFrequentDirection = directionFrequency.entrySet().stream().max(Map.Entry.comparingByValue()).map(Map.Entry::getKey).orElse("Unknown");

        // Returns first the current line direction, then the most frequent direction
        return Arrays.asList(routeDirectionStops, mostFrequentDirection);
    }

    /**
     * The trip of each vehicle of the schedule (the last departure of a vehicle that serves several), with the
     * directions of findLineRouteInfo, computed once per line and direction instead of once per route.
     */
    public static Map<Id<Vehicle>, TransitTripInfo> byVehicle(TransitSchedule schedule) {
        Map<Id<Vehicle>, TransitTripInfo> vehicleToTripInfo = new HashMap<>();
        for (TransitLine line : schedule.getTransitLines().values()) {
            String lineId = line.getId().toString();
            String lineName = line.getName() == null ? lineId : line.getName();
            Map<Id<TransitRoute>, List<String>> directions = findLineRouteInfos(line);
            for (TransitRoute route : line.getRoutes().values()) {
                List<String> routeLineInfo = directions.get(route.getId());
                String routeId = route.getId().toString();
                for (Departure dep : route.getDepartures().values()) {
                    Id<Vehicle> vehicleId = dep.getVehicleId();
                    if (vehicleId != null) {
                        vehicleToTripInfo.put(vehicleId, new TransitTripInfo(lineId, lineName, routeId,
                                dep.getId().toString(), routeLineInfo.get(0), routeLineInfo.get(1)));
                    }
                }
            }
        }
        return vehicleToTripInfo;
    }

    /** findLineRouteInfo of all the routes of a line, in one pass per direction (the last character of a route id). */
    static Map<Id<TransitRoute>, List<String>> findLineRouteInfos(TransitLine line) {
        Map<Character, Map<String, Integer>> frequencies = new HashMap<>();
        Map<Id<TransitRoute>, String> routeStops = new HashMap<>();
        for (TransitRoute route : line.getRoutes().values()) {
            String routeId = route.getId().toString();
            Map<String, Integer> directionFrequency = frequencies.computeIfAbsent(
                    routeId.charAt(routeId.length() - 1), k -> new HashMap<>());
            List<TransitRouteStop> stops = route.getStops();
            if (stops.isEmpty()) {
                routeStops.put(route.getId(), "");
                continue;
            }
            String key = stops.get(0).getStopFacility().getName() + "->"
                    + stops.get(stops.size() - 1).getStopFacility().getName();
            directionFrequency.merge(key, 1, Integer::sum);
            routeStops.put(route.getId(), key);
        }
        Map<Character, String> mostFrequent = new HashMap<>();
        frequencies.forEach((direction, directionFrequency) -> mostFrequent.put(direction, directionFrequency
                .entrySet().stream().max(Map.Entry.comparingByValue()).map(Map.Entry::getKey).orElse("Unknown")));
        Map<Id<TransitRoute>, List<String>> result = new HashMap<>();
        for (TransitRoute route : line.getRoutes().values()) {
            String routeId = route.getId().toString();
            result.put(route.getId(), Arrays.asList(routeStops.get(route.getId()),
                    mostFrequent.get(routeId.charAt(routeId.length() - 1))));
        }
        return result;
    }
}
