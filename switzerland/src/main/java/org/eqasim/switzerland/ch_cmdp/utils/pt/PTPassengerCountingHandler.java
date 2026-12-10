package org.eqasim.switzerland.ch_cmdp.utils.pt;

import java.io.IOException;
import java.io.Writer;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;

import org.eqasim.core.components.transit.events.PublicTransitEvent;
import org.matsim.api.core.v01.Id;
import org.matsim.api.core.v01.events.GenericEvent;
import org.matsim.api.core.v01.events.PersonEntersVehicleEvent;
import org.matsim.api.core.v01.events.PersonLeavesVehicleEvent;
import org.matsim.api.core.v01.events.handler.GenericEventHandler;
import org.matsim.api.core.v01.events.handler.PersonEntersVehicleEventHandler;
import org.matsim.api.core.v01.events.handler.PersonLeavesVehicleEventHandler;
import org.matsim.core.api.experimental.events.VehicleArrivesAtFacilityEvent;
import org.matsim.core.api.experimental.events.VehicleDepartsAtFacilityEvent;
import org.matsim.core.api.experimental.events.handler.VehicleArrivesAtFacilityEventHandler;
import org.matsim.core.api.experimental.events.handler.VehicleDepartsAtFacilityEventHandler;
import org.matsim.pt.transitSchedule.api.TransitRoute;
import org.matsim.pt.transitSchedule.api.TransitRouteStop;
import org.matsim.pt.transitSchedule.api.TransitSchedule;
import org.matsim.pt.transitSchedule.api.TransitStopFacility;
import org.matsim.vehicles.Vehicle;

/**
 * The boardings and alightings of each PT vehicle arrival at a stop, from the physical vehicle events (QSim) or from the
 * timetable rides (pt_transit events, DSim). A vehicle at a stop points to the counter of its arrival, so a boarding or
 * an alighting is one map lookup.
 */
public class PTPassengerCountingHandler implements VehicleArrivesAtFacilityEventHandler,
        VehicleDepartsAtFacilityEventHandler, PersonEntersVehicleEventHandler, PersonLeavesVehicleEventHandler,
        GenericEventHandler, PtOutputAnalyser.Output {

    private static final int BIN_SIZE = 900; // 15 minutes in seconds
    private static final String UNKNOWN = "unknown";

    /** An arrival of a vehicle at a stop: the rows of the output. */
    private record BinKey(int time, Id<TransitStopFacility> stopId, String lineId, String routeId, String departureId,
            Id<Vehicle> vehicleId) {
    }

    /** The counts of an arrival, with the labels of its first event. */
    private static final class Counter {
        final int timeBin;
        final String lineName;
        final String routeDirection;
        final String lineMainDirection;
        int boardings = 0;
        int alightings = 0;

        Counter(int timeBin, String lineName, String routeDirection, String lineMainDirection) {
            this.timeBin = timeBin;
            this.lineName = lineName;
            this.routeDirection = routeDirection;
            this.lineMainDirection = lineMainDirection;
        }
    }

    /** A route of the schedule: its labels and its stops by facility (several on a loop). */
    private record RouteData(TransitTripInfo info, Map<Id<TransitStopFacility>, List<TransitRouteStop>> stops) {
    }

    private final Map<Id<Vehicle>, Counter> vehicleArrivalMap = new HashMap<>();
    private final Map<BinKey, Counter> binCounts = new HashMap<>();
    private final Map<Id<Vehicle>, TransitTripInfo> vehicleToLineRoute;
    private final TransitSchedule schedule;
    private final Map<TransitRoute, RouteData> scheduledRoutes = new IdentityHashMap<>();

    public PTPassengerCountingHandler(Map<Id<Vehicle>, TransitTripInfo> vehicleToLineRoute) {
        this(vehicleToLineRoute, null);
    }

    /** The schedule resolves timetable ride events, which do not have physical vehicle events. */
    public PTPassengerCountingHandler(Map<Id<Vehicle>, TransitTripInfo> vehicleToLineRoute, TransitSchedule schedule) {
        this.vehicleToLineRoute = vehicleToLineRoute;
        this.schedule = schedule;
    }

    @Override
    public void handleEvent(VehicleArrivesAtFacilityEvent event) {
        TransitTripInfo lineRoute = vehicleToLineRoute.get(event.getVehicleId());
        Counter counter = lineRoute == null
                ? counter(event.getTime(), event.getFacilityId(), UNKNOWN, UNKNOWN, UNKNOWN, UNKNOWN, UNKNOWN,
                        UNKNOWN, event.getVehicleId())
                : counter(event.getTime(), event.getFacilityId(), lineRoute, lineRoute.departureId,
                        event.getVehicleId());
        vehicleArrivalMap.put(event.getVehicleId(), counter);
    }

    @Override
    public void handleEvent(VehicleDepartsAtFacilityEvent event) {
        // Remove the vehicle from tracking: we no longer count boardings/alightings
        vehicleArrivalMap.remove(event.getVehicleId());
    }

    @Override
    public void handleEvent(PersonEntersVehicleEvent event) {
        Counter counter = vehicleArrivalMap.get(event.getVehicleId());
        if (counter != null) { // else not a PT vehicle at a stop
            counter.boardings++;
        }
    }

    @Override
    public void handleEvent(PersonLeavesVehicleEvent event) {
        Counter counter = vehicleArrivalMap.get(event.getVehicleId());
        if (counter != null) {
            counter.alightings++;
        }
    }

    /** One completed timetable ride contributes one boarding and one alighting, also for transfers. */
    @Override
    public void handleEvent(GenericEvent event) {
        if (!PublicTransitEvent.TYPE.equals(event.getEventType())) return;
        if (schedule == null) {
            throw new IllegalStateException("A transit schedule is required to count pt_transit events");
        }
        PublicTransitEvent pt = event instanceof PublicTransitEvent transit ? transit : PublicTransitEvent.convert(event);
        var line = schedule.getTransitLines().get(pt.getTransitLineId());
        var route = line.getRoutes().get(pt.getTransitRouteId());
        var departure = route.getDepartures().get(pt.getDepartureId());
        // Cache the direction labels and the stops per route, not per passenger or departure.
        var data = scheduledRoutes.computeIfAbsent(route, key -> {
            var directions = TransitTripInfo.findLineRouteInfo(line, route);
            var info = new TransitTripInfo(line.getId().toString(),
                    line.getName() == null ? line.getId().toString() : line.getName(), route.getId().toString(),
                    "", directions.get(0), directions.get(1));
            Map<Id<TransitStopFacility>, List<TransitRouteStop>> stops = new HashMap<>();
            for (TransitRouteStop stop : route.getStops()) {
                stops.computeIfAbsent(stop.getStopFacility().getId(), k -> new ArrayList<>(1)).add(stop);
            }
            return new RouteData(info, stops);
        });
        // vehicleDepartureTime is the departure from the boarding stop, not from the route origin.
        // Match its offset so repeated visits to the same stop on a loop are distinguished.
        TransitRouteStop boardingStop = null;
        for (TransitRouteStop stop : data.stops().getOrDefault(pt.getAccessStopId(), List.of())) {
            if (Math.abs(departure.getDepartureTime() + stop.getDepartureOffset().orElse(Double.NaN)
                    - pt.getVehicleDepartureTime()) < 1e-6) {
                boardingStop = stop;
                break;
            }
        }
        if (boardingStop == null) {
            throw new IllegalArgumentException(
                    "Cannot resolve boarding stop for pt_transit on " + route.getId() + "/" + departure.getId());
        }
        // Physical vehicle events group boardings by vehicle arrival at the stop. Use the same convention.
        double boardingArrival = departure.getDepartureTime()
                + boardingStop.getArrivalOffset().orElse(boardingStop.getDepartureOffset().seconds());
        String departureId = departure.getId().toString();
        counter(boardingArrival, pt.getAccessStopId(), data.info(), departureId, departure.getVehicleId()).boardings++;
        counter(pt.getTime(), pt.getEgressStopId(), data.info(), departureId, departure.getVehicleId()).alightings++;
    }

    private Counter counter(double time, Id<TransitStopFacility> stop, TransitTripInfo info, String departure,
            Id<Vehicle> vehicle) {
        return counter(time, stop, info.lineId, info.lineName, info.routeId, departure, info.routeDirection,
                info.routeMainDirection, vehicle);
    }

    private Counter counter(double time, Id<TransitStopFacility> stop, String lineId, String lineName, String routeId,
            String departure, String routeDirection, String lineMainDirection, Id<Vehicle> vehicle) {
        var key = new BinKey((int) time, stop, lineId, routeId, departure, vehicle);
        return binCounts.computeIfAbsent(key,
                ignored -> new Counter((int) time / BIN_SIZE, lineName, routeDirection, lineMainDirection));
    }

    @Override
    public void reset(int iteration) {
        vehicleArrivalMap.clear();
        binCounts.clear();
    }

    private static final Comparator<Map.Entry<BinKey, Counter>> ORDER = Comparator
            .<Map.Entry<BinKey, Counter>>comparingInt(e -> e.getKey().time())
            .thenComparing(e -> String.valueOf(e.getKey().stopId()))
            .thenComparing(e -> String.valueOf(e.getKey().lineId()))
            .thenComparing(e -> String.valueOf(e.getKey().routeId()))
            .thenComparing(e -> String.valueOf(e.getKey().departureId()))
            .thenComparing(e -> String.valueOf(e.getKey().vehicleId()));

    /** The arrivals with a boarding or an alighting, by time (then stop, line, route, departure, vehicle). */
    @Override
    public void writeCSV(String path) throws IOException {
        try (Writer writer = CsvOutput.open(path)) {
            writer.write("time_bin;stop_id;line_id;line_name;route_id;route_direction;line_main_direction;vehicle_id;"
                    + "boardings;alightings\n");

            List<Map.Entry<BinKey, Counter>> sortedEntries = new ArrayList<>(binCounts.size());
            for (Map.Entry<BinKey, Counter> entry : binCounts.entrySet()) {
                Counter c = entry.getValue();
                if (c.boardings > 0 || c.alightings > 0) {
                    sortedEntries.add(entry);
                }
            }
            sortedEntries.sort(ORDER);

            StringBuilder row = new StringBuilder(200);
            for (Map.Entry<BinKey, Counter> entry : sortedEntries) {
                BinKey k = entry.getKey();
                Counter c = entry.getValue();
                row.setLength(0);
                CsvOutput.appendTime(row, c.timeBin * BIN_SIZE).append(';')
                        .append(k.stopId()).append(';')
                        .append(k.lineId()).append(';')
                        .append(c.lineName).append(';')
                        .append(k.routeId()).append(';')
                        .append(c.routeDirection).append(';')
                        .append(c.lineMainDirection).append(';')
                        .append(k.vehicleId()).append(';')
                        .append(c.boardings).append(';')
                        .append(c.alightings).append('\n');
                writer.append(row);
            }
        }
    }
}
