package org.eqasim.core.scenario.cutter.transit;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedList;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.eqasim.core.scenario.cutter.extent.ScenarioExtent;
import org.matsim.api.core.v01.Id;
import org.matsim.core.utils.collections.Tuple;
import org.matsim.core.utils.misc.OptionalTime;
import org.matsim.pt.transitSchedule.api.Departure;
import org.matsim.pt.transitSchedule.api.MinimalTransferTimes;
import org.matsim.pt.transitSchedule.api.MinimalTransferTimes.MinimalTransferTimesIterator;
import org.matsim.pt.transitSchedule.api.TransitLine;
import org.matsim.pt.transitSchedule.api.TransitRoute;
import org.matsim.pt.transitSchedule.api.TransitRouteStop;
import org.matsim.pt.transitSchedule.api.TransitSchedule;
import org.matsim.pt.transitSchedule.api.TransitScheduleFactory;
import org.matsim.pt.transitSchedule.api.TransitStopFacility;
import org.matsim.utils.objectattributes.attributable.AttributesUtils;

public class TransitScheduleCutter {
	private final static Logger log = LogManager.getLogger(TransitScheduleCutter.class);

	private final ScenarioExtent extent;
	private final StopSequenceCrossingPointFinder crossingPointFinder;

	public TransitScheduleCutter(ScenarioExtent extent, StopSequenceCrossingPointFinder crossingPointFinder) {
		this.extent = extent;
		this.crossingPointFinder = crossingPointFinder;
	}

	private record StopRange(int first, int last) { }

	private StopRange retainedStops(List<TransitRouteStop> stops) {
		if (stops.size() < 2) return null;
		var crossings = crossingPointFinder.findCrossingPoints(stops);
		if (crossings.isEmpty()) {
			return extent.isInside(stops.getFirst().getStopFacility().getCoord())
					? new StopRange(0, stops.size() - 1) : null;
		}
		// Keep one outside neighbour at each boundary and all intermediate excursions.
		var first = crossings.getFirst();
		var last = crossings.getLast();
		return new StopRange(first.isOutgoing ? 0 : first.index,
				last.isOutgoing ? last.index + 1 : stops.size() - 1);
	}

	private static OptionalTime shifted(OptionalTime offset, double shift, TransitRoute route, int index) {
		if (offset.isUndefined()) return offset;
		if (offset.seconds() < shift) {
			throw new IllegalArgumentException("Offset before new origin on route " + route.getId() + ", stop " + index);
		}
		return OptionalTime.defined(offset.seconds() - shift);
	}

	private static TransitRouteStop rebaseStop(TransitRoute route, int index, double shift, TransitScheduleFactory factory) {
		var stop = route.getStops().get(index);
		var arrival = shifted(stop.getArrivalOffset(), shift, route, index);
		var departure = stop.getDepartureOffset();
		// pt2matsim writes 00:00:00 for a terminal without an onward departure.
		// Preserve that sentinel. Replacing it with the arrival creates an extra
		// QSim hold when awaitDeparture is true and the vehicle arrives early.
		boolean terminalPlaceholder = index == route.getStops().size() - 1 && departure.orElse(-1) == 0;
		if (!terminalPlaceholder) {
			departure = shifted(departure, shift, route, index);
		}
		var copy = factory.createTransitRouteStop(stop.getStopFacility(), arrival, departure);
		copy.setAwaitDepartureTime(stop.isAwaitDepartureTime());
		copy.setAllowBoarding(stop.isAllowBoarding());
		copy.setAllowAlighting(stop.isAllowAlighting());
		copy.setMinimumStopDuration(stop.getMinimumStopDuration());
		return copy;
	}

	private TransitRoute reduceRoute(TransitRoute original, TransitScheduleFactory factory) {
		var stops = original.getStops();
		var range = retainedStops(stops);
		if (range == null) return null;

		// Spawn at the retained arrival, preserving dwell and every absolute service time.
		// This also repairs previously cut schedules whose first offset is still positive.
		var first = stops.get(range.first());
		double shift = first.getArrivalOffset().or(first.getDepartureOffset()).orElseThrow(
				() -> new IllegalArgumentException("Missing origin time on route " + original.getId()));
		var retained = new ArrayList<TransitRouteStop>(range.last() - range.first() + 1);
		for (int i = range.first(); i <= range.last(); i++) {
			retained.add(shift == 0 ? stops.get(i) : rebaseStop(original, i, shift, factory));
		}
		var path = TransitLinkSequence.clip(original, range.first(), range.last());
		var route = factory.createTransitRoute(original.getId(), path, retained, original.getTransportMode());
		route.setDescription(original.getDescription());
		AttributesUtils.copyAttributesFromTo(original, route);

		for (Departure source : original.getDepartures().values()) {
			var departure = factory.createDeparture(source.getId(), source.getDepartureTime() + shift);
			departure.setVehicleId(source.getVehicleId());
			AttributesUtils.copyAttributesFromTo(source, departure);
			departure.setChainedDepartures(source.getChainedDepartures());
			route.addDeparture(departure);
		}
		return route;
	}

	private TransitLine reduceLine(TransitLine originalLine, TransitScheduleFactory factory) {
		TransitLine reducedLine = factory.createTransitLine(originalLine.getId());
		reducedLine.setName(originalLine.getName());
		AttributesUtils.copyAttributesFromTo(originalLine, reducedLine);

		for (TransitRoute originalRoute : originalLine.getRoutes().values()) {
			TransitRoute reducedRoute = reduceRoute(originalRoute, factory);

			if (reducedRoute != null) {
				reducedLine.addRoute(reducedRoute);
			}
		}

		return reducedLine.getRoutes().size() == 0 ? null : reducedLine;
	}

	private static void retainConnections(TransitSchedule schedule, Departure departure) {
		if (departure.getChainedDepartures().isEmpty()) return;
		departure.setChainedDepartures(departure.getChainedDepartures().stream().filter(chain -> {
			var target = schedule.getTransitLines().get(chain.getChainedTransitLineId());
			if (target == null) return false;
			var service = target.getRoutes().get(chain.getChainedRouteId());
			return service != null && service.getDepartures().containsKey(chain.getChainedDepartureId());
		}).toList());
	}

	public void run(TransitSchedule schedule) {
		log.info("Cutting transit schedule ...");
		ScheduleInfo originalInfo = getInfo(schedule);

		TransitScheduleFactory factory = schedule.getFactory();

		List<TransitLine> originalLines = new LinkedList<>(schedule.getTransitLines().values());
		originalLines.forEach(schedule::removeTransitLine);

		for (TransitLine originalLine : originalLines) {
			TransitLine reducedLine = reduceLine(originalLine, factory);

			if (reducedLine != null) {
				schedule.addTransitLine(reducedLine);
			}
		}

		List<TransitStopFacility> originalFacilities = new LinkedList<>(schedule.getFacilities().values());
		Set<TransitStopFacility> reducedFacilities = new HashSet<>();

		for (TransitLine line : schedule.getTransitLines().values()) {
			for (TransitRoute route : line.getRoutes().values()) {
				// Connections to removed services must not dangle in the output XML.
				route.getDepartures().values().forEach(departure -> retainConnections(schedule, departure));
				for (TransitRouteStop stop : route.getStops()) {
					reducedFacilities.add(stop.getStopFacility());
				}
			}
		}

		originalFacilities.forEach(schedule::removeStopFacility);
		reducedFacilities.forEach(schedule::addStopFacility);

		MinimalTransferTimes minimalTransferTimes = schedule.getMinimalTransferTimes();
		MinimalTransferTimesIterator iterator = minimalTransferTimes.iterator();
		Set<Id<TransitStopFacility>> reducedIds = reducedFacilities.stream().map(f -> f.getId())
				.collect(Collectors.toSet());

		Set<Tuple<Id<TransitStopFacility>, Id<TransitStopFacility>>> removeRelations = new HashSet<>();

		while (iterator.hasNext()) {
			iterator.next();

			if (!reducedIds.contains(iterator.getFromStopId()) || !reducedIds.contains(iterator.getToStopId())) {
				removeRelations.add(new Tuple<>(iterator.getFromStopId(), iterator.getToStopId()));
			}
		}

		removeRelations.forEach(t -> minimalTransferTimes.remove(t.getFirst(), t.getSecond()));

		ScheduleInfo finalInfo = getInfo(schedule);

		log.info("Finished cutting transit schedule.");
		log.info("  Before: " + originalInfo);
		log.info("   After: " + finalInfo);
	}

	private class ScheduleInfo {
		final public int numberOfLines;
		final public int numberOfRoutes;
		final public int numberOfStops;

		public ScheduleInfo(int numberOfLines, int numberOfRoutes, int numberOfStops) {
			this.numberOfLines = numberOfLines;
			this.numberOfRoutes = numberOfRoutes;
			this.numberOfStops = numberOfStops;
		}

		@Override
		public String toString() {
			return String.format("# Lines: % 6d, # Routes: % 6d, # Stops: % 6d", numberOfLines, numberOfRoutes,
					numberOfStops);
		}
	}

	private ScheduleInfo getInfo(TransitSchedule schedule) {
		int numberOfLines = schedule.getTransitLines().size();
		int numberOfRoutes = 0;
		int numberOfStops = schedule.getFacilities().size();

		for (TransitLine line : schedule.getTransitLines().values()) {
			numberOfRoutes += line.getRoutes().size();
		}

		return new ScheduleInfo(numberOfLines, numberOfRoutes, numberOfStops);
	}
}
