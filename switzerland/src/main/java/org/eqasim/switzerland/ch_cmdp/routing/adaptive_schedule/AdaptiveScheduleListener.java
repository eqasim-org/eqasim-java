package org.eqasim.switzerland.ch_cmdp.routing.adaptive_schedule;

import com.google.inject.Inject;
import java.util.*;
import org.apache.logging.log4j.LogManager;
import org.matsim.api.core.v01.Id;
import org.matsim.api.core.v01.events.*;
import org.matsim.api.core.v01.events.handler.TransitDriverStartsEventHandler;
import org.matsim.core.api.experimental.events.*;
import org.matsim.core.api.experimental.events.handler.*;
import org.matsim.core.controler.events.*;
import org.matsim.core.controler.listener.*;
import org.matsim.pt.transitSchedule.api.*;
import org.matsim.vehicles.Vehicle;

/** Collect bounded route-stop aggregates, not full event histories; updates run after mobsim has joined its workers. */
public final class AdaptiveScheduleListener implements TransitDriverStartsEventHandler,
        VehicleArrivesAtFacilityEventHandler, VehicleDepartsAtFacilityEventHandler, AfterMobsimListener, ShutdownListener {
    private final AdaptiveScheduleState state;
    private final Map<Id<Vehicle>, Service> vehicles = new HashMap<>();
    private static final class Service {
        final AdaptiveScheduleState.RouteKey key; final double departure; int next;
        Service(AdaptiveScheduleState.RouteKey key, double departure) { this.key = key; this.departure = departure; }
    }
    @Inject public AdaptiveScheduleListener(AdaptiveScheduleState state) {
        this.state = state;
        LogManager.getLogger(getClass()).info("Adaptive PT timetable: active={}, eligible routes={}", state.isActive(), state.routes.size());
    }
    @Override public synchronized void reset(int iteration) { vehicles.clear(); }
    @Override public synchronized void handleEvent(TransitDriverStartsEvent event) {
        vehicles.remove(event.getVehicleId());
        var key = new AdaptiveScheduleState.RouteKey(event.getTransitLineId().toString(), event.getTransitRouteId().toString());
        var route = state.routes.get(key);
        if (route == null) return;
        var departure = route.getDepartures().get(event.getDepartureId());
        if (departure != null) vehicles.put(event.getVehicleId(), new Service(key, departure.getDepartureTime()));
    }
    @Override public synchronized void handleEvent(VehicleArrivesAtFacilityEvent event) {
        observe(event.getVehicleId(), event.getFacilityId(), event.getTime(), false);
    }
    @Override public synchronized void handleEvent(VehicleDepartsAtFacilityEvent event) {
        observe(event.getVehicleId(), event.getFacilityId(), event.getTime(), true);
    }
    private void observe(Id<Vehicle> vehicle, Id<TransitStopFacility> facility, double time, boolean departure) {
        var service = vehicles.get(vehicle); if (service == null) return;
        var stops = state.routes.get(service.key).getStops();
        for (int i = service.next; i < stops.size(); i++) if (stops.get(i).getStopFacility().getId().equals(facility)) {
            var stop = stops.get(i); var offset = departure ? stop.getDepartureOffset() : stop.getArrivalOffset();
            if (offset.isDefined()) state.observe(service.key, i, departure, time - service.departure - offset.seconds());
            service.next = departure ? i + 1 : i;
            if (service.next == stops.size()) vehicles.remove(vehicle);
            return;
        }
    }
    @Override public void notifyAfterMobsim(AfterMobsimEvent event) {
        var cfg = state.scenario.getConfig(); int iteration = event.getIteration();
        if (state.isActive() && ((iteration - cfg.controller().getFirstIteration() + 1) % state.config.getUpdateInterval() == 0
                || state.config.isUpdateAtLastIteration() && iteration == cfg.controller().getLastIteration())) {
            long start = System.nanoTime(); boolean changed = state.update();
            double sum = 0, max = 0; int shifted = 0, count = 0;
            var predicted = state.snapshot().schedule();
            for (var item : state.routes.entrySet()) {
                var key = item.getKey(); var original = item.getValue();
                var updated = predicted.getTransitLines().get(originalLineId(key)).getRoutes().get(original.getId());
                for (int i = 0; i < original.getStops().size(); i++) {
                    var before = original.getStops().get(i).getArrivalOffset();
                    var after = updated.getStops().get(i).getArrivalOffset();
                    if (before.isDefined() && after.isDefined()) {
                        double delta = after.seconds() - before.seconds(); count++; sum += delta;
                        max = Math.max(max, delta); if (delta > 1e-9) shifted++;
                    }
                }
            }
            LogManager.getLogger(getClass()).info("Adaptive PT timetable after iteration {}: changed={}, version={}, learning took {} s; "
                            + "arrival offsets: {} shifted / {}, mean shift {} s, max shift {} s",
                    iteration, changed, state.snapshot().version(), (System.nanoTime() - start) / 1e9,
                    shifted, count, count == 0 ? 0 : sum / count, max);
        }
    }
    private static Id<TransitLine> originalLineId(AdaptiveScheduleState.RouteKey key) { return Id.create(key.line(), TransitLine.class); }
    @Override public void notifyShutdown(ShutdownEvent event) {
        if (!state.isActive()) return;
        var dir = state.scenario.getConfig().controller().getOutputDirectory();
        if (state.config.isWriteOriginalSchedule()) new TransitScheduleWriter(state.scenario.getTransitSchedule())
                .writeFile(java.nio.file.Path.of(dir, "original_transitSchedule.xml.gz").toString());
        if (state.config.isWriteAdaptiveSchedule()) new TransitScheduleWriter(state.snapshot().schedule())
                .writeFile(java.nio.file.Path.of(dir, "adaptive_transitSchedule.xml.gz").toString());
    }
}
