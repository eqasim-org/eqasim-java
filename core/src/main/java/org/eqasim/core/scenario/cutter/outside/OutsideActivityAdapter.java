package org.eqasim.core.scenario.cutter.outside;

import org.eqasim.core.scenario.cutter.network.RoadNetwork;
import org.matsim.api.core.v01.network.Link;
import org.matsim.api.core.v01.population.Activity;
import org.matsim.api.core.v01.population.Person;
import org.matsim.api.core.v01.population.Leg;
import org.matsim.api.core.v01.population.Plan;
import org.matsim.api.core.v01.population.PlanElement;
import org.matsim.api.core.v01.population.Population;
import org.matsim.core.network.NetworkUtils;
import org.matsim.core.population.routes.NetworkRoute;
import org.matsim.pt.routes.TransitPassengerRoute;
import org.matsim.facilities.ActivityFacilities;
import org.matsim.facilities.ActivityFacility;

public class OutsideActivityAdapter {
	final private RoadNetwork roadNetwork;

	public OutsideActivityAdapter(RoadNetwork roadNetwork) {
		this.roadNetwork = roadNetwork;
	}

	public void run(Population population, ActivityFacilities facilities) {
		OutsideFacilityAdapter facilityAdapter = new OutsideFacilityAdapter(facilities);

		for (Person person : population.getPersons().values()) {
			for (Plan plan : person.getPlans()) {
				for (PlanElement element : plan.getPlanElements()) {
					if (element instanceof Activity) {
						Activity activity = (Activity) element;

						if (activity.getType().equals("outside")) {
							ActivityFacility assigned = activity.getFacilityId() == null ? null
									: facilities.getFacilities().get(activity.getFacilityId());
							// A newly clipped activity can move away from its old facility.
							// Otherwise retain the existing facility and its authoritative link.
							if (assigned != null && assigned.getLinkId() != null
									&& roadNetwork.getLinks().containsKey(assigned.getLinkId())
									&& assigned.getCoord() != null && assigned.getCoord().equals(activity.getCoord())) {
								activity.setLinkId(assigned.getLinkId());
								continue;
							}
							Link activityLink = null;

							if (activity.getLinkId() != null) {
								activityLink = roadNetwork.getLinks().get(activity.getLinkId());
							}
							// change this part because roadNetwork can in some cases not contain the activity link (a bike link for example)
							if (activityLink == null) {
								activityLink = NetworkUtils.getNearestLink(roadNetwork, activity.getCoord());
							}

							// check if activity link is still null, if so, we cannot do anything and just skip this activity
							if (activityLink == null) {
								throw new NullPointerException("The activity link is null for this activity. Here are the coordinates of the activity: "
										+ activity.getCoord() + ". \nThis should not happen, but we ignore the reason why this is happening for now, but it should be investigated in the future.");
							}

							ActivityFacility facility = facilityAdapter.getFacility(activityLink,
									activity.getCoord() == null ? activityLink.getCoord() : activity.getCoord());

							activity.setCoord(facility.getCoord());
							activity.setLinkId(facility.getLinkId());
							activity.setFacilityId(facility.getId());
						}
					}
				}

				// Generic routes do not encode a network path: update their endpoints after assigning boundary links.
				for (int i = 1; i < plan.getPlanElements().size(); i += 2) {
					Leg leg = (Leg) plan.getPlanElements().get(i);
					if (leg.getRoute() != null && !(leg.getRoute() instanceof NetworkRoute)
							&& !(leg.getRoute() instanceof TransitPassengerRoute)) {
						leg.getRoute().setStartLinkId(((Activity) plan.getPlanElements().get(i - 1)).getLinkId());
						leg.getRoute().setEndLinkId(((Activity) plan.getPlanElements().get(i + 1)).getLinkId());
					}
				}

				Activity lastActivity = (Activity) plan.getPlanElements().get(plan.getPlanElements().size() - 1);

				if (lastActivity.getType().equals("outside")) {
					lastActivity.setEndTimeUndefined();
				}
			}
		}
	}
}
