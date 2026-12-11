package org.eqasim.switzerland.ch_cmdp.routing.precomputed;

import java.util.ArrayList;
import java.util.List;
import org.matsim.api.core.v01.Id;
import org.matsim.api.core.v01.network.Link;
import org.matsim.api.core.v01.population.*;
import org.matsim.core.population.PopulationUtils;
import org.matsim.core.population.routes.NetworkRoute;
import org.matsim.core.population.routes.RouteUtils;
import org.matsim.core.router.RoutingRequest;

/** Private snapshots with compact link indices; each request receives independently mutable plan elements. */
final class BikeRouteTemplate {
    private final List<Part> parts;
    private final double accessTime, accessDistance;

    BikeRouteTemplate(List<? extends PlanElement> elements) {
        if (elements == null || elements.isEmpty()) throw new IllegalStateException("No network bike route");
        var snapshots = new ArrayList<Part>();
        int bikeLegs = 0;
        double time = 0, distance = 0;
        for (var element : elements) {
            if (element instanceof Activity activity) {
                if (activity.getMaximumDuration().orElse(0) != 0)
                    throw new IllegalStateException("Precomputed bike routes require zero-duration interaction activities");
                snapshots.add(new Stage(PopulationUtils.createActivity(activity)));
            } else if (element instanceof Leg leg) {
                if (leg.getRoute() == null || leg.getTravelTime().isUndefined())
                    throw new IllegalStateException("Incomplete network bike route");
                var copy = PopulationUtils.createLeg(leg);
                if (leg.getMode().equals("bike")) {
                    if (!(leg.getRoute() instanceof NetworkRoute route))
                        throw new IllegalStateException("Expected a network route for bike");
                    if (route.getStartLinkId() == null || route.getEndLinkId() == null)
                        throw new IllegalStateException("Missing bike network-route endpoints");
                    int[] links = new int[route.getLinkIds().size() + 2];
                    links[0] = route.getStartLinkId().index();
                    for (int i = 0; i < route.getLinkIds().size(); i++) links[i + 1] = route.getLinkIds().get(i).index();
                    links[links.length - 1] = route.getEndLinkId().index();
                    copy.setRoute(null);
                    snapshots.add(new BikeLeg(copy, links, route.getVehicleId()));
                    bikeLegs++;
                } else {
                    if (!leg.getMode().equals("walk")) throw new IllegalStateException("Unexpected bike access mode " + leg.getMode());
                    copy.setRoute(leg.getRoute().clone());
                    time += leg.getTravelTime().seconds();
                    distance += leg.getRoute().getDistance();
                    snapshots.add(new AccessLeg(copy));
                }
            } else throw new IllegalStateException("Unexpected element in bike itinerary: " + element);
        }
        if (bikeLegs != 1 || !Double.isFinite(time) || !Double.isFinite(distance) || time < 0 || distance < 0)
            throw new IllegalStateException("Expected one network bike leg and finite nonnegative access metrics");
        parts = List.copyOf(snapshots);
        accessTime = time;
        accessDistance = distance;
    }

    List<? extends PlanElement> restore(RoutingRequest request, PrecomputedRoutes.Entry entry) {
        var result = new ArrayList<PlanElement>(parts.size());
        // Retain access/egress, capping its contribution when the imported total is smaller.
        double timeScale = accessTime > entry.time ? entry.time / accessTime : 1;
        double distanceScale = accessDistance > entry.distance ? entry.distance / accessDistance : 1;
        double now = request.getDepartureTime();
        for (Part part : parts) {
            if (part instanceof Stage stage) {
                var copy = PopulationUtils.createActivity(stage.template);
                copy.setStartTime(now); copy.setEndTime(now); copy.setMaximumDuration(0);
                result.add(copy);
            } else {
                Leg leg;
                double time, distance;
                if (part instanceof BikeLeg bike) {
                    leg = PopulationUtils.createLeg(bike.template);
                    var links = new ArrayList<Id<Link>>(bike.links.length - 2);
                    for (int i = 1; i < bike.links.length - 1; i++) links.add(Id.get(bike.links[i], Link.class));
                    var route = RouteUtils.createLinkNetworkRouteImpl(Id.get(bike.links[0], Link.class),
                            Id.get(bike.links[bike.links.length - 1], Link.class));
                    route.setLinkIds(route.getStartLinkId(), links, route.getEndLinkId());
                    route.setVehicleId(bike.vehicle);
                    leg.setRoute(route);
                    time = Math.max(0, entry.time - accessTime * timeScale);
                    distance = Math.max(0, entry.distance - accessDistance * distanceScale);
                    leg.getAttributes().putAttribute(PrecomputedRoutes.PRECOMPUTED, true);
                } else {
                    var access = ((AccessLeg) part).template;
                    leg = PopulationUtils.createLeg(access);
                    leg.setRoute(access.getRoute().clone());
                    time = access.getTravelTime().seconds() * timeScale;
                    distance = access.getRoute().getDistance() * distanceScale;
                }
                leg.setDepartureTime(now); leg.setTravelTime(time);
                leg.getRoute().setTravelTime(time); leg.getRoute().setDistance(distance);
                result.add(leg);
                now += time;
            }
        }
        return result;
    }

    private sealed interface Part permits Stage, AccessLeg, BikeLeg { }
    private record Stage(Activity template) implements Part { }
    private record AccessLeg(Leg template) implements Part { }
    private record BikeLeg(Leg template, int[] links, Id<org.matsim.vehicles.Vehicle> vehicle) implements Part { }
}
