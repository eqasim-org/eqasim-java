package org.eqasim.switzerland.ch_cmdp.utils.pt;

import java.io.IOException;
import java.io.Writer;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.matsim.api.core.v01.Id;
import org.matsim.api.core.v01.events.LinkEnterEvent;
import org.matsim.api.core.v01.events.PersonEntersVehicleEvent;
import org.matsim.api.core.v01.events.PersonLeavesVehicleEvent;
import org.matsim.api.core.v01.events.handler.LinkEnterEventHandler;
import org.matsim.api.core.v01.events.handler.PersonEntersVehicleEventHandler;
import org.matsim.api.core.v01.events.handler.PersonLeavesVehicleEventHandler;
import org.matsim.api.core.v01.network.Link;
import org.matsim.vehicles.Vehicle;

/**
 * The passengers of the PT vehicles on each link, by 15-minute bin and transit route (the drivers, whose ids contain
 * "pt_", are not passengers). Only the vehicles of the schedule are followed: one map lookup per event.
 */
public class PTLinkVolumesHandler
        implements PersonEntersVehicleEventHandler, PersonLeavesVehicleEventHandler, LinkEnterEventHandler,
        PtOutputAnalyser.Output {

    private static final int BIN_SIZE = 900; // 15 minutes in seconds

    /** A transit route of the schedule: one instance per route, so the keys compare and hash by identity. */
    private static final class RouteInfo {
        final String lineId;
        final String lineName;
        final String routeId;
        final String routeDirection;
        final String lineMainDirection;

        RouteInfo(TransitTripInfo info) {
            this.lineId = info.lineId;
            this.lineName = info.lineName;
            this.routeId = info.routeId;
            this.routeDirection = info.routeDirection;
            this.lineMainDirection = info.routeMainDirection;
        }
    }

    /** A PT vehicle: its route and its current number of passengers. */
    private static final class VehicleState {
        final RouteInfo route;
        int passengers;

        VehicleState(RouteInfo route) {
            this.route = route;
        }
    }

    private record LinkBinKey(int timeBin, Id<Link> linkId, RouteInfo route) {
    }

    private static final class Count {
        int passengers;
    }

    private final Map<Id<Vehicle>, VehicleState> vehicles = new HashMap<>();
    private final Map<LinkBinKey, Count> linkNbPassengers = new HashMap<>();

    public PTLinkVolumesHandler(Map<Id<Vehicle>, TransitTripInfo> vehicleToLineRoute) {
        // the vehicles of the departures of a route share its RouteInfo (as before, a line and route id is one key)
        Map<List<String>, RouteInfo> routes = new HashMap<>();
        vehicleToLineRoute.forEach((vehicle, info) -> vehicles.put(vehicle, new VehicleState(routes.computeIfAbsent(
                List.of(String.valueOf(info.lineId), String.valueOf(info.lineName), String.valueOf(info.routeId)),
                k -> new RouteInfo(info)))));
    }

    @Override
    public void handleEvent(LinkEnterEvent event) {
        VehicleState vehicle = vehicles.get(event.getVehicleId());
        if (vehicle == null || vehicle.passengers <= 0) {
            return;
        }
        int timeBin = (int) event.getTime() / BIN_SIZE;
        linkNbPassengers.computeIfAbsent(new LinkBinKey(timeBin, event.getLinkId(), vehicle.route), k -> new Count())
                .passengers += vehicle.passengers;
    }

    @Override
    public void handleEvent(PersonLeavesVehicleEvent event) {
        VehicleState vehicle = vehicles.get(event.getVehicleId());
        if (vehicle != null && !isDriver(event.getPersonId().toString())) {
            vehicle.passengers--;
        }
    }

    @Override
    public void handleEvent(PersonEntersVehicleEvent event) {
        VehicleState vehicle = vehicles.get(event.getVehicleId());
        if (vehicle != null && !isDriver(event.getPersonId().toString())) {
            vehicle.passengers++;
        }
    }

    private static boolean isDriver(String personId) {
        return personId.contains("pt_");
    }

    @Override
    public void reset(int iteration) {
        linkNbPassengers.clear();
        for (VehicleState vehicle : vehicles.values()) {
            vehicle.passengers = 0;
        }
    }

    @Override
    public void writeCSV(String filePath) throws IOException {
        try (Writer writer = CsvOutput.open(filePath)) {
            writer.write("timeBin;linkId;lineId;lineName;routeId;route_direction;line_main_direction;passengers\n");

            List<Map.Entry<LinkBinKey, Count>> sorted = new ArrayList<>(linkNbPassengers.entrySet());
            sorted.sort(Comparator.comparingInt(e -> e.getKey().timeBin()));

            StringBuilder row = new StringBuilder(160);
            for (Map.Entry<LinkBinKey, Count> entry : sorted) {
                LinkBinKey key = entry.getKey();
                RouteInfo route = key.route();
                row.setLength(0);
                CsvOutput.appendTime(row, key.timeBin() * BIN_SIZE).append(';')
                        .append(key.linkId()).append(';')
                        .append(route.lineId).append(';')
                        .append(route.lineName).append(';')
                        .append(route.routeId).append(';')
                        .append(route.routeDirection).append(';')
                        .append(route.lineMainDirection).append(';')
                        .append(entry.getValue().passengers).append('\n');
                writer.append(row);
            }
        }
    }
}
