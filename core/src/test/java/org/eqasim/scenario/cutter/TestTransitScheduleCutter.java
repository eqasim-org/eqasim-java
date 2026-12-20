package org.eqasim.scenario.cutter;

import java.util.ArrayList;
import java.util.List;
import java.util.stream.IntStream;

import org.eqasim.core.scenario.cutter.extent.ScenarioExtent;
import org.eqasim.core.scenario.cutter.transit.DefaultStopSequenceCrossingPointFinder;
import org.eqasim.core.scenario.cutter.transit.TransitScheduleCutter;
import org.junit.Test;
import org.matsim.api.core.v01.Coord;
import org.matsim.api.core.v01.Id;
import org.matsim.core.config.ConfigUtils;
import org.matsim.core.population.routes.LinkNetworkRouteFactory;
import org.matsim.core.population.routes.NetworkRoute;
import org.matsim.core.scenario.ScenarioUtils;
import org.matsim.core.utils.misc.OptionalTime;
import org.matsim.pt.transitSchedule.api.Departure;
import org.matsim.pt.transitSchedule.api.TransitLine;
import org.matsim.pt.transitSchedule.api.TransitRoute;
import org.matsim.pt.transitSchedule.api.TransitRouteStop;
import org.matsim.pt.transitSchedule.api.TransitSchedule;
import org.matsim.pt.transitSchedule.api.TransitStopFacility;

import static org.junit.Assert.*;

public class TestTransitScheduleCutter {
    private final ScenarioExtent extent = new ScenarioExtent() {
        public boolean isInside(Coord coord) { return coord.getY() == 1; }
        public List<Coord> computeEuclideanIntersections(Coord from, Coord to) { return List.of(); }
        public Coord getInteriorPoint() { return new Coord(0, 1); }
    };

    private void check(boolean[] inside, int first, int last) {
        var schedule = ScenarioUtils.createScenario(ConfigUtils.createConfig()).getTransitSchedule();
        var factory = schedule.getFactory();
        var stops = new ArrayList<TransitRouteStop>();
        for (int i = 0; i < inside.length; i++) {
            var stop = factory.createTransitStopFacility(Id.create("stop" + i,
                    org.matsim.pt.transitSchedule.api.TransitStopFacility.class),
                    new Coord(i, inside[i] ? 1 : 0), false);
            stop.setLinkId(Id.createLinkId(i));
            schedule.addStopFacility(stop);
            stops.add(factory.createTransitRouteStop(stop, i * 60.0, i * 60.0));
        }
        NetworkRoute networkRoute = (NetworkRoute) new LinkNetworkRouteFactory()
                .createRoute(Id.createLinkId(0), Id.createLinkId(inside.length - 1));
        networkRoute.setLinkIds(Id.createLinkId(0), IntStream.range(1, inside.length - 1)
                .mapToObj(Id::createLinkId).toList(), Id.createLinkId(inside.length - 1));
        var route = factory.createTransitRoute(Id.create("route",
                org.matsim.pt.transitSchedule.api.TransitRoute.class), networkRoute, stops, "pt");
        var departure = factory.createDeparture(Id.create("departure",
                org.matsim.pt.transitSchedule.api.Departure.class), 3600);
        departure.setVehicleId(Id.createVehicleId("bus"));
        route.addDeparture(departure);
        var line = factory.createTransitLine(Id.create("line",
                org.matsim.pt.transitSchedule.api.TransitLine.class));
        line.addRoute(route);
        schedule.addTransitLine(line);

        new TransitScheduleCutter(extent, new DefaultStopSequenceCrossingPointFinder(extent)).run(schedule);

        if (first < 0) {
            assertTrue(schedule.getTransitLines().isEmpty());
            assertTrue(schedule.getFacilities().isEmpty());
            return;
        }
        var reduced = schedule.getTransitLines().get(line.getId()).getRoutes().get(route.getId());
        assertEquals(last - first + 1, reduced.getStops().size());
        assertEquals(0, reduced.getStops().getFirst().getArrivalOffset().seconds(), 0);
        assertEquals(last - first + 1, schedule.getFacilities().size());
        assertEquals(Id.createLinkId(first), reduced.getRoute().getStartLinkId());
        assertEquals(Id.createLinkId(last), reduced.getRoute().getEndLinkId());
        assertEquals(IntStream.range(first + 1, last).mapToObj(Id::createLinkId).toList(),
                reduced.getRoute().getLinkIds());
        assertEquals(departure.getVehicleId(), reduced.getDepartures().get(departure.getId()).getVehicleId());
        for (int i = first; i <= last; i++) {
            var original = stops.get(i);
            var cut = reduced.getStops().get(i - first);
            assertSame(original.getStopFacility(), cut.getStopFacility());
            double base = reduced.getDepartures().get(departure.getId()).getDepartureTime();
            assertEquals(departure.getDepartureTime() + original.getDepartureOffset().seconds(),
                    base + cut.getDepartureOffset().seconds(), 1e-9);
            assertEquals(departure.getDepartureTime() + original.getArrivalOffset().seconds(),
                    base + cut.getArrivalOffset().seconds(), 1e-9);
        }
    }

    @Test public void retainsAdjacentOutsideStops() {
        check(new boolean[]{false, false, true, true, false, false}, 1, 4);
    }

    @Test public void retainsFullSequenceAcrossRepeatedCrossings() {
        check(new boolean[]{false, false, true, false, false, true, false, false}, 1, 6);
    }

    @Test public void retainsSingleInsideStopAndBothOutsideNeighbours() {
        check(new boolean[]{false, false, true, false, false}, 1, 3);
    }

    @Test public void handlesRoutesStartingOrEndingInside() {
        check(new boolean[]{true, true, false, false}, 0, 2);
        check(new boolean[]{false, false, true, true}, 1, 3);
    }

    @Test public void handlesEntirelyInsideAndOutsideRoutes() {
        check(new boolean[]{true, true, true}, 0, 2);
        check(new boolean[]{false, false, false}, -1, -1);
    }
    private final TransitSchedule schedule = ScenarioUtils.createScenario(ConfigUtils.createConfig()).getTransitSchedule();
    private final TransitScheduleCutter cutter = new TransitScheduleCutter(extent, new DefaultStopSequenceCrossingPointFinder(extent));

    private TransitRouteStop stop(String id, int link, boolean inside, OptionalTime arrival, OptionalTime departure) {
        var factory = schedule.getFactory();
        var facility = factory.createTransitStopFacility(Id.create(id, TransitStopFacility.class),
                new Coord(link, inside ? 1 : 0), false);
        facility.setLinkId(Id.createLinkId(link));
        schedule.addStopFacility(facility);
        return factory.createTransitRouteStop(facility, arrival, departure);
    }

    private TransitRoute service(List<TransitRouteStop> stops, int... path) {
        var factory = schedule.getFactory();
        var line = factory.createTransitLine(Id.create("line", TransitLine.class));
        var links = IntStream.of(path).mapToObj(Id::createLinkId).toList();
        var route = (NetworkRoute) new LinkNetworkRouteFactory().createRoute(links.getFirst(), links.getLast());
        route.setLinkIds(links.getFirst(), links.subList(1, links.size() - 1), links.getLast());
        var service = factory.createTransitRoute(Id.create("service", TransitRoute.class), route, stops, "bus");
        for (int time : List.of(24000, 85200)) {
            var dep = factory.createDeparture(Id.create(time, Departure.class), time);
            dep.setVehicleId(Id.createVehicleId("bus" + time));
            service.addDeparture(dep);
        }
        line.addRoute(service);
        schedule.addTransitLine(line);
        return service;
    }

    private TransitRoute cut() {
        cutter.run(schedule);
        return schedule.getTransitLines().values().iterator().next().getRoutes().values().iterator().next();
    }

    @Test public void rebasesPreviouslyCutServiceOnceAndKeepsOperatingRulesAndMetadata() {
        var origin = stop("Mont-Blanc", 0, true, OptionalTime.defined(5100), OptionalTime.defined(5160));
        origin.setAllowBoarding(false);
        origin.setAllowAlighting(false);
        origin.setAwaitDepartureTime(true);
        origin.setMinimumStopDuration(30);
        var terminal = stop("Gare", 1, true, OptionalTime.defined(6300), OptionalTime.zeroSeconds());
        terminal.setAwaitDepartureTime(true);
        var original = service(List.of(origin, terminal), 0, 1);
        var line = schedule.getTransitLines().values().iterator().next();
        line.setName("Y81");
        line.getAttributes().putAttribute("agencyId", "agency");
        original.setDescription("Mont-Blanc to Gare");
        original.getAttributes().putAttribute("direction_id", 1);
        var first = original.getDepartures().get(Id.create(24000, Departure.class));
        first.getAttributes().putAttribute("trip_id", "trip");
        var next = schedule.getFactory().createChainedDeparture(line.getId(), original.getId(), Id.create(85200, Departure.class));
        var removed = schedule.getFactory().createChainedDeparture(line.getId(), Id.create("removed", TransitRoute.class), first.getId());
        first.setChainedDepartures(List.of(next, removed));

        for (int pass = 0; pass < 2; pass++) {
            var result = cut();
            var retained = schedule.getTransitLines().get(line.getId());
            assertEquals("Y81", retained.getName());
            assertEquals("agency", retained.getAttributes().getAttribute("agencyId"));
            assertEquals(original.getDescription(), result.getDescription());
            assertEquals(1, result.getAttributes().getAttribute("direction_id"));
            var departure = result.getDepartures().get(first.getId());
            assertEquals("trip", departure.getAttributes().getAttribute("trip_id"));
            assertEquals(List.of(next), departure.getChainedDepartures());
            assertEquals(29100, departure.getDepartureTime(), 0);
            assertEquals(90300, result.getDepartures().get(next.getChainedDepartureId()).getDepartureTime(), 0);
            var start = result.getStops().getFirst();
            assertEquals(0, start.getArrivalOffset().seconds(), 0);
            assertEquals(60, start.getDepartureOffset().seconds(), 0);
            assertFalse(start.isAllowBoarding());
            assertFalse(start.isAllowAlighting());
            assertTrue(start.isAwaitDepartureTime());
            assertEquals(30, start.getMinimumStopDuration(), 0);
            assertEquals(1200, result.getStops().getLast().getArrivalOffset().seconds(), 0);
            assertTrue(result.getStops().getLast().isAwaitDepartureTime());
            assertEquals(0, result.getStops().getLast().getDepartureOffset().seconds(), 0);
        }
        assertEquals(5100, origin.getArrivalOffset().seconds(), 0);
    }

    @Test public void preservesRealTerminalDepartureAndDwell() {
        service(List.of(stop("a", 0, true, OptionalTime.defined(60), OptionalTime.defined(75)),
                stop("b", 1, true, OptionalTime.defined(120), OptionalTime.defined(145))), 0, 1);
        var result = cut();
        assertEquals(15, result.getStops().getFirst().getDepartureOffset().seconds(), 0);
        assertEquals(60, result.getStops().getLast().getArrivalOffset().seconds(), 0);
        assertEquals(85, result.getStops().getLast().getDepartureOffset().seconds(), 0);
    }

    @Test public void preservesUndefinedOffsets() {
        service(List.of(stop("a", 0, true, OptionalTime.undefined(), OptionalTime.defined(300)),
                stop("b", 1, true, OptionalTime.defined(600), OptionalTime.undefined())), 0, 1);
        var result = cut();
        assertTrue(result.getStops().getFirst().getArrivalOffset().isUndefined());
        assertEquals(0, result.getStops().getFirst().getDepartureOffset().seconds(), 0);
        assertEquals(300, result.getStops().getLast().getArrivalOffset().seconds(), 0);
        assertTrue(result.getStops().getLast().getDepartureOffset().isUndefined());
    }

    @Test public void clipsAtCorrectPassThroughBothBoundaryLinks() {
        var stops = new ArrayList<TransitRouteStop>();
        int[] path = {1, 2, 1, 3, 4, 5, 4};
        for (int i = 0; i < path.length; i++) {
            var time = OptionalTime.defined(i * 60);
            stops.add(stop("stop" + i, path[i], i == 3, time, time));
        }
        service(stops, path);
        var result = cut();
        assertEquals(Id.createLinkId(1), result.getRoute().getStartLinkId());
        assertEquals(List.of(Id.createLinkId(3)), result.getRoute().getLinkIds());
        assertEquals(Id.createLinkId(4), result.getRoute().getEndLinkId());
    }

    @Test public void distinguishesSharedLinkFromRepeatedVisit() {
        var zero = OptionalTime.zeroSeconds();
        var first = stop("a", 1, false, zero, zero);
        var again = schedule.getFactory().createTransitRouteStop(first.getStopFacility(), 60, 60);
        var shared = stop("b", 1, true, OptionalTime.defined(60), OptionalTime.defined(60));
        var last = stop("c", 3, true, OptionalTime.defined(120), OptionalTime.defined(120));
        service(List.of(first, again, shared, last), 1, 2, 1, 3);
        var result = cut();
        assertTrue(result.getRoute().getLinkIds().isEmpty());
        assertEquals(3, result.getStops().size());
    }

    @Test public void rejectsOutOfOrderStopLink() {
        var zero = OptionalTime.zeroSeconds();
        service(List.of(stop("a", 1, true, zero, zero), stop("b", 3, true, zero, zero),
                stop("c", 2, true, zero, zero)), 1, 2, 3);
        assertTrue(assertThrows(IllegalArgumentException.class, this::cut).getMessage().contains("service"));
    }
}
