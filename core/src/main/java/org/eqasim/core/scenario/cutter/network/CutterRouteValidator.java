package org.eqasim.core.scenario.cutter.network;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import org.matsim.api.core.v01.Id;
import org.matsim.api.core.v01.Scenario;
import org.matsim.api.core.v01.network.Link;
import org.matsim.api.core.v01.population.Leg;
import org.matsim.core.network.NetworkUtils;
import org.matsim.core.population.routes.NetworkRoute;

/** Check actual routes too: connectivity cleaning can remove a mode from a preserved route's links. */
public final class CutterRouteValidator {
    private CutterRouteValidator() { }

    public static void check(Scenario scenario, Set<String> networkModes) {
        for (var person : scenario.getPopulation().getPersons().values()) for (var plan : person.getPlans()) {
            for (var element : plan.getPlanElements()) {
                if (!(element instanceof Leg leg) || !networkModes.contains(leg.getMode())
                        || !(leg.getRoute() instanceof NetworkRoute route)) continue;
                List<Id<Link>> links = new ArrayList<>(route.getLinkIds().size() + 2);
                links.add(route.getStartLinkId()); links.addAll(route.getLinkIds());
                if (links.size() > 1 || !route.getStartLinkId().equals(route.getEndLinkId())) links.add(route.getEndLinkId());
                for (int i = 0; i < links.size(); i++) {
                    Link link = scenario.getNetwork().getLinks().get(links.get(i));
                    if (link == null || !link.getAllowedModes().contains(leg.getMode())) {
                        throw invalid(person.getId().toString(), leg.getMode(), "link " + links.get(i)
                                + " is missing or no longer allows this mode");
                    }
                    if (i > 0) {
                        Link previous = scenario.getNetwork().getLinks().get(links.get(i - 1));
                        if (!previous.getToNode().getId().equals(link.getFromNode().getId())) {
                            throw invalid(person.getId().toString(), leg.getMode(), "discontinuous links "
                                    + previous.getId() + " -> " + link.getId());
                        }
                    }
                    var restrictions = NetworkUtils.getDisallowedNextLinks(link);
                    if (restrictions == null) continue;
                    for (var sequence : restrictions.getDisallowedLinkSequences(leg.getMode())) {
                        if (sequence.size() > links.size() - i - 1) continue;
                        boolean matches = true;
                        for (int j = 0; j < sequence.size(); j++) {
                            if (!sequence.get(j).equals(links.get(i + j + 1))) { matches = false; break; }
                        }
                        if (matches) throw invalid(person.getId().toString(), leg.getMode(),
                                "prohibited turn sequence " + link.getId() + " -> " + sequence);
                    }
                }
            }
        }
    }

    private static IllegalStateException invalid(String person, String mode, String reason) {
        return new IllegalStateException("Invalid retained " + mode + " route for person " + person + ": " + reason
                + ". Reroute on the cut network (do not use --skip-routing for these routes), or repair the input route.");
    }
}
