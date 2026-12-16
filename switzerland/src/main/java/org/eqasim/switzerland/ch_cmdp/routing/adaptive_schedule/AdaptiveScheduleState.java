package org.eqasim.switzerland.ch_cmdp.routing.adaptive_schedule;

import java.util.*;
import ch.sbb.matsim.config.SBBTransitConfigGroup;
import org.matsim.api.core.v01.Scenario;
import org.matsim.core.config.ConfigUtils;
import org.matsim.pt.transitSchedule.api.*;
import org.matsim.core.utils.misc.OptionalTime;

/** Publishes immutable routing timetables at iteration barriers; observations always reference the operating schedule. */
public final class AdaptiveScheduleState {
    private static final String ELEMENT = AdaptiveScheduleState.class.getName();
    public record Snapshot(TransitSchedule schedule, long version) { }
    record RouteKey(String line, String route) { }
    final Scenario scenario;
    final AdaptiveScheduleConfigGroup config;
    final Map<RouteKey, TransitRoute> routes = new HashMap<>();
    private final Map<RouteKey, double[]> samples = new HashMap<>(), delays = new HashMap<>();
    private volatile Snapshot snapshot;

    public static AdaptiveScheduleState get(Scenario scenario) {
        synchronized (scenario) {
            var state = (AdaptiveScheduleState) scenario.getScenarioElement(ELEMENT);
            if (state == null) {
                state = new AdaptiveScheduleState(scenario);
                scenario.addScenarioElement(ELEMENT, state);
            }
            return state;
        }
    }

    private AdaptiveScheduleState(Scenario scenario) {
        this.scenario = scenario;
        config = ConfigUtils.addOrGetModule(scenario.getConfig(), AdaptiveScheduleConfigGroup.class);
        config.validate();
        var cfg = scenario.getConfig();
        if (config.isEnabled() && cfg.transit().isUseTransit() && "qsim".equals(cfg.controller().getMobsim())) {
            Set<String> selected = new HashSet<>();
            for (String mode : config.getModes().split(",")) if (!mode.isBlank()) selected.add(mode.trim());
            var deterministic = ConfigUtils.addOrGetModule(cfg, SBBTransitConfigGroup.class).getDeterministicServiceModes();
            for (var line : scenario.getTransitSchedule().getTransitLines().values()) for (var route : line.getRoutes().values()) {
                String mode = route.getTransportMode();
                if (route.getRoute() != null && !deterministic.contains(mode)
                        && (selected.isEmpty() || selected.contains(mode)) && !route.getDepartures().isEmpty()) {
                    var key = new RouteKey(line.getId().toString(), route.getId().toString());
                    routes.put(key, route); delays.put(key, new double[route.getStops().size() * 2]);
                }
            }
        }
        snapshot = new Snapshot(scenario.getTransitSchedule(), 0);
    }

    public boolean isActive() { return !routes.isEmpty(); }
    public Snapshot snapshot() { return snapshot; }
    public Scenario routingScenario(Snapshot value) { return new RoutingScheduleScenario(scenario, value.schedule()); }

    synchronized void observe(RouteKey key, int index, boolean departure, double delay) {
        if (!Double.isFinite(delay)) return;
        var data = samples.computeIfAbsent(key, k -> new double[routes.get(k).getStops().size() * 4]);
        int slot = index * 4 + (departure ? 2 : 0);
        data[slot] += Math.min(config.getMaximumDelaySeconds(), Math.max(0, delay)); data[slot + 1]++;
    }

    /** Learn window means without accumulating a delay on top of a previously adjusted timetable. */
    public synchronized boolean update() {
        boolean changed = false;
        for (var item : samples.entrySet()) {
            var old = delays.get(item.getKey()); var data = item.getValue();
            for (int i = 0; i < old.length; i++) if (data[i * 2 + 1] >= config.getMinimumObservations()) {
                double next = old[i] + config.getLearningRate() * (data[i * 2] / data[i * 2 + 1] - old[i]);
                changed |= Math.abs(next - old[i]) > 1e-9; old[i] = next;
            }
        }
        samples.clear();
        if (changed) snapshot = new Snapshot(copySchedule(), snapshot.version() + 1);
        return changed;
    }

    private TransitSchedule copySchedule() {
        var original = scenario.getTransitSchedule();
        var copy = original.getFactory().createTransitSchedule(); var factory = copy.getFactory();
        // Facilities and departure records are shared read-only; only route stop offsets are replaced.
        original.getFacilities().values().forEach(copy::addStopFacility);
        original.getAttributes().getAsMap().forEach(copy.getAttributes()::putAttribute);
        var transfers = original.getMinimalTransferTimes().iterator();
        while (transfers.hasNext()) { transfers.next(); copy.getMinimalTransferTimes().set(transfers.getFromStopId(), transfers.getToStopId(), transfers.getSeconds()); }
        for (var line : original.getTransitLines().values()) {
            var newLine = factory.createTransitLine(line.getId()); newLine.setName(line.getName());
            line.getAttributes().getAsMap().forEach(newLine.getAttributes()::putAttribute);
            for (var route : line.getRoutes().values()) {
                var delta = delays.get(new RouteKey(line.getId().toString(), route.getId().toString()));
                // Unmonitored services keep their original offsets. Routing snapshots are read-only.
                if (delta == null) {
                    newLine.addRoute(route);
                    continue;
                }
                var stops = new ArrayList<TransitRouteStop>(route.getStops().size()); double previous = 0;
                for (int i = 0; i < route.getStops().size(); i++) {
                    var stop = route.getStops().get(i);
                    var arrival = stop.getArrivalOffset(); var departure = stop.getDepartureOffset();
                    if (arrival.isDefined()) arrival = OptionalTime.defined(Math.max(previous, arrival.seconds() + delta[i * 2]));
                    if (departure.isDefined()) departure = OptionalTime.defined(Math.max(arrival.orElse(previous), departure.seconds() + delta[i * 2 + 1]));
                    previous = departure.orElse(arrival.orElse(previous));
                    if (arrival.equals(stop.getArrivalOffset()) && departure.equals(stop.getDepartureOffset())) {
                        stops.add(stop);
                        continue;
                    }
                    var newStop = factory.createTransitRouteStop(stop.getStopFacility(), arrival, departure);
                    newStop.setAwaitDepartureTime(stop.isAwaitDepartureTime());
                    newStop.setAllowBoarding(stop.isAllowBoarding()); newStop.setAllowAlighting(stop.isAllowAlighting()); stops.add(newStop);
                }
                var newRoute = factory.createTransitRoute(route.getId(), route.getRoute(), stops, route.getTransportMode());
                newRoute.setDescription(route.getDescription()); route.getAttributes().getAsMap().forEach(newRoute.getAttributes()::putAttribute);
                route.getDepartures().values().forEach(newRoute::addDeparture); newLine.addRoute(newRoute);
            }
            copy.addTransitLine(newLine);
        }
        return copy;
    }
}
