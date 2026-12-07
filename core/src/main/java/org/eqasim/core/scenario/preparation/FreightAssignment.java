package org.eqasim.core.scenario.preparation;

import org.eqasim.core.components.network_calibration.demand_calibration.subpopulations.crossborder.CrossBorderActivityRules;
import org.matsim.api.core.v01.network.Link;
import org.matsim.api.core.v01.network.Network;
import org.matsim.api.core.v01.population.Activity;
import org.matsim.api.core.v01.population.Person;
import org.matsim.api.core.v01.population.Plan;
import org.matsim.api.core.v01.population.PlanElement;
import org.matsim.api.core.v01.population.Population;
import org.matsim.core.network.NetworkUtils;
import org.matsim.core.utils.collections.QuadTree;
import org.matsim.facilities.ActivityFacilities;
import org.matsim.facilities.ActivityFacility;

/**
 * Fill missing freight facilities for legacy inputs. Explicit facility choices
 * belong to the demand producer and must survive preparation unchanged.
 */
public class FreightAssignment {
	private final QuadTree<ActivityFacility> index;
	private final ActivityFacilities facilities;
	private final Network network;

	public FreightAssignment(Network network, ActivityFacilities facilities) {
		this.facilities = facilities;
		this.network = network;
		double[] bounds = NetworkUtils.getBoundingBox(network.getNodes().values());
		index = new QuadTree<>(bounds[0], bounds[1], bounds[2], bounds[3]);

		for (ActivityFacility facility : facilities.getFacilities().values()) {
			Link link = network.getLinks().get(facility.getLinkId());
			if (link != null && link.getAllowedModes().contains("truck")
                    && !CrossBorderActivityRules.isBoundaryFacility(facility.getId())) {
				index.put(link.getCoord().getX(), link.getCoord().getY(), facility);
			}
		}
	}

	public void run(Population population) {
		for (Person person : population.getPersons().values()) {
			Boolean isFreight = (Boolean) person.getAttributes().getAttribute("isFreight");

			if (isFreight != null && isFreight) {
				for (Plan plan : person.getPlans()) {
					for (PlanElement element : plan.getPlanElements()) {
						if (element instanceof Activity) {
							Activity activity = (Activity) element;
							if (activity.getFacilityId() != null) {
								ActivityFacility assigned = facilities.getFacilities().get(activity.getFacilityId());
								Link assignedLink = assigned == null ? null : network.getLinks().get(assigned.getLinkId());
								if (assignedLink == null || !assignedLink.getAllowedModes().contains("truck")) {
									throw new IllegalArgumentException("Invalid freight facility "
											+ activity.getFacilityId() + " for person " + person.getId());
								}
								continue;
							}
							ActivityFacility facility = index.getClosest(activity.getCoord().getX(),
									activity.getCoord().getY());
							if (facility == null) {
								throw new IllegalStateException("No truck-compatible facility for person " + person.getId());
							}

							activity.setFacilityId(facility.getId());
							activity.setCoord(facility.getCoord());
						}
					}
				}
			}
		}
	}
}
