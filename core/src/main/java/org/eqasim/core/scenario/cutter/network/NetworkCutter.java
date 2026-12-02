package org.eqasim.core.scenario.cutter.network;

import java.util.HashSet;
import java.util.Set;
import java.util.HashMap;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.eqasim.core.scenario.cutter.extent.LinkRegionClassifier;
import org.matsim.api.core.v01.Id;
import org.matsim.api.core.v01.Scenario;
import org.matsim.api.core.v01.TransportMode;
import org.matsim.api.core.v01.network.Link;
import org.matsim.api.core.v01.network.Network;
import org.matsim.api.core.v01.network.Node;
import org.matsim.api.core.v01.population.Activity;
import org.matsim.api.core.v01.population.Leg;
import org.matsim.api.core.v01.population.Person;
import org.matsim.api.core.v01.population.Plan;
import org.matsim.api.core.v01.population.PlanElement;
import org.matsim.api.core.v01.population.Route;
import org.matsim.core.population.routes.NetworkRoute;
import org.matsim.core.network.turnRestrictions.DisallowedNextLinksUtils;
import org.matsim.facilities.ActivityFacility;
import org.matsim.pt.PtConstants;
import org.matsim.pt.transitSchedule.api.TransitLine;
import org.matsim.pt.transitSchedule.api.TransitRoute;
import org.matsim.pt.transitSchedule.api.TransitStopFacility;

public class NetworkCutter {
	private final static Logger log = LogManager.getLogger(NetworkCutter.class);

	private final MinimumNetworkFinder minimumNetworkFinder;
	private final Scenario scenario;
	private final java.util.Map<String, Set<Id<Link>>> requiredPerMode = new HashMap<>();

	public NetworkCutter(Scenario scenario, MinimumNetworkFinder minimumNetworkFinder) {
		this.minimumNetworkFinder = minimumNetworkFinder;
		this.scenario = scenario;
	}

	public void run(Network network) throws InterruptedException {
		run(network, Set.of(TransportMode.car));
	}

	public void run(Network network, Set<String> modes) throws InterruptedException {
		log.info("Cutting the network ...");
		requiredPerMode.clear();

		int originalNumberOfLinks = network.getLinks().size();
		int originalNumberOfNodes = network.getNodes().size();

		// Collect all links that within the area
		Set<Id<Link>> retainedLinkIds = new HashSet<>();
		Set<Id<Link>> requiredLinkIds = new HashSet<>();

		for (Link link : network.getLinks().values()) {
			if (LinkRegionClassifier.isInside(link)) {
				retainedLinkIds.add(link.getId());
				requiredLinkIds.add(link.getId());
			}

			if (link.getId().toString().contains("outside")) {
				retainedLinkIds.add(link.getId());
				requiredLinkIds.add(link.getId());
			}
		}

		// Collect all links that are needed by the population
		for (Person person : scenario.getPopulation().getPersons().values()) {
			for (Plan plan : person.getPlans()) {
				for (PlanElement element : plan.getPlanElements()) {
					if (element instanceof Activity) {
						Activity activity = (Activity) element;

						if (!activity.getType().equals(PtConstants.TRANSIT_ACTIVITY_TYPE)) {
							retainedLinkIds.add(activity.getLinkId());
							requiredLinkIds.add(activity.getLinkId());
						}
					} else {
						Leg leg = (Leg) element;
						Route route = leg.getRoute();

						if (route instanceof NetworkRoute) {
							NetworkRoute networkRoute = (NetworkRoute) route;

							retainedLinkIds.add(networkRoute.getStartLinkId());
							retainedLinkIds.add(networkRoute.getEndLinkId());
							retainedLinkIds.addAll(networkRoute.getLinkIds());
						}
					}
				}
			}
		}

		// Collect all links that are needed by the public transit lines
		for (TransitLine transitLine : scenario.getTransitSchedule().getTransitLines().values()) {
			for (TransitRoute transitRoute : transitLine.getRoutes().values()) {
				NetworkRoute networkRoute = transitRoute.getRoute();

				retainedLinkIds.add(networkRoute.getStartLinkId());
				retainedLinkIds.add(networkRoute.getEndLinkId());
				retainedLinkIds.addAll(networkRoute.getLinkIds());
			}
		}

		for (TransitStopFacility facility : scenario.getTransitSchedule().getFacilities().values()) {
			retainedLinkIds.add(facility.getLinkId());
			requiredLinkIds.add(facility.getLinkId());
		}

		// Collect all facilities
		for (ActivityFacility facility : scenario.getActivityFacilities().getFacilities().values()) {
			retainedLinkIds.add(facility.getLinkId());
			requiredLinkIds.add(facility.getLinkId());
		}

		// Ordinary activity/facility anchors need both directions to the reference network,
		// including for potential mode changes. Entrances need only the outward direction;
		// exits need only the inward direction. Route interiors are already retained.

		Set<Id<Link>> allRetainedLinkIds = new HashSet<>();
		allRetainedLinkIds.addAll(retainedLinkIds);

		for (String mode : modes) {
			log.info("\t Finding the minimum network for mode " + mode + " ...");

			Set<Id<Link>> requiredModeLinkIds = new HashSet<>();
			// Route interiors must be retained, but are not independent departure/arrival anchors.
			// In particular, a source/sink's connecting road need not support the reverse journey.
			for (Id<Link> linkId : requiredLinkIds) {
				if (network.getLinks().get(linkId).getAllowedModes().contains(mode)) {
					requiredModeLinkIds.add(linkId);
				}
			}
			allRetainedLinkIds.addAll(minimumNetworkFinder.run(requiredModeLinkIds, mode));
			requiredPerMode.put(mode, Set.copyOf(requiredModeLinkIds));
		}

		// Note that this means, that public transit lines CANNOT change their routes in
		// the simulation if this is desired (at least not outside of the scenario
		// extent).

		BorderEndpointDuplicator.retainPairs(network, allRetainedLinkIds);
		Set<Id<Node>> allRetainedNodeIds = new HashSet<>();

		for (Id<Link> linkId : allRetainedLinkIds) {
			allRetainedNodeIds.add(network.getLinks().get(linkId).getFromNode().getId());
			allRetainedNodeIds.add(network.getLinks().get(linkId).getToNode().getId());
		}

		Set<Id<Link>> allRemovedLinkIds = new HashSet<>(network.getLinks().keySet());
		Set<Id<Node>> allRemovedNodeIds = new HashSet<>(network.getNodes().keySet());

		allRemovedLinkIds.removeAll(allRetainedLinkIds);
		allRemovedNodeIds.removeAll(allRetainedNodeIds);

		allRemovedLinkIds.forEach(id -> network.removeLink(id));
		allRemovedNodeIds.forEach(id -> network.removeNode(id));

		int finalNumberOfNodes = network.getNodes().size();
		int finalNumberOfLinks = network.getLinks().size();

		log.info("Finished cutting the network.");
		log.info("  Number of nodes before: " + originalNumberOfNodes);
		log.info("  Number of links before: " + originalNumberOfLinks);
		log.info("  Number of nodes now: " + finalNumberOfNodes);
		log.info("  Number of links now: " + finalNumberOfLinks);
	}

	public void keepLargestConnectedPartPerMode(Network network, Set<String> modes) {
		var retainedPerMode = new HashMap<String, Set<Id<Link>>>();
		for (String mode : modes) {
			if (network.getLinks().values().stream().noneMatch(link -> link.getAllowedModes().contains(mode))) {
				continue;
			}

			// Sources and sinks do not belong to the strongly connected core by design.
			var connectivity = TerminalNetworkConnectivity.analyze(network, mode);
			var disconnectedRequired = new HashSet<>(requiredPerMode.getOrDefault(mode, Set.of()));
			// Duplicated border links must satisfy standard two-way connectivity, never silently lose car.
			if (TransportMode.car.equals(mode)) {
				for (Link link : network.getLinks().values()) {
					if (BorderEndpointDuplicator.isConnector(link) && BorderEndpointDuplicator.hasReverseDuplicate(link)) {
						disconnectedRequired.add(link.getId());
						disconnectedRequired.add(BorderEndpointDuplicator.duplicateId(link));
					}
				}
			}
			disconnectedRequired.removeAll(connectivity.retainedLinks());
			if (!disconnectedRequired.isEmpty()) {
				throw new IllegalStateException("Cut network disconnects required links for mode " + mode
						+ " with turn restrictions: " + disconnectedRequired.stream().sorted().limit(10).toList()
						+ "; cannot remove their mode or write an incomplete scenario");
			}
			retainedPerMode.put(mode, connectivity.retainedLinks());
			log.info("Connectivity for {}: {} ordinary core links, {} terminal/corridor links retained (turn-aware)",
					mode, connectivity.coreLinks().size(), connectivity.retainedLinks().size() - connectivity.coreLinks().size());
		}

		// Validate every mode first, so a failing terminal cannot leave half-applied mode changes.
		for (var entry : retainedPerMode.entrySet()) {
			String mode = entry.getKey();
			for (Link link : network.getLinks().values()) {
				if (link.getAllowedModes().contains(mode) && !entry.getValue().contains(link.getId())) {
					Set<String> updated = new HashSet<>(link.getAllowedModes());
					updated.remove(mode);
					link.setAllowedModes(updated);
				}
			}
		}
		// Prune only restriction sequences made irrelevant by removed links/modes; valid restrictions survive.
		DisallowedNextLinksUtils.clean(network);
	}

}
