package org.eqasim.core.scenario.cutter.network;

import java.util.Set;

import org.eqasim.core.components.routing.speedy.SpeedyNetworkConnectivity;
import org.matsim.api.core.v01.Id;
import org.matsim.api.core.v01.network.Link;
import org.matsim.api.core.v01.network.Network;

/** Preserve legal terminal corridors without weakening ordinary-network connectivity or adding modes. */
final class TerminalNetworkConnectivity {
    private TerminalNetworkConnectivity() { }

    static SpeedyNetworkConnectivity.Result analyze(Network network, String mode) {
        var result = inspect(network, mode);
        if (!result.unreachableSources().isEmpty()) {
            throw unreachable(result.unreachableSources(), "ENTRANCE", mode, "connector -> ordinary core");
        }
        if (!result.unreachableSinks().isEmpty()) {
            throw unreachable(result.unreachableSinks(), "EXIT", mode, "ordinary core -> connector");
        }
        return result;
    }

    static SpeedyNetworkConnectivity.Result inspect(Network network, String mode) {
        var entrances = network.getLinks().values().stream().filter(link -> link.getAllowedModes().contains(mode)
                && BorderEndpointRole.of(link) == BorderEndpointRole.ENTRANCE).map(Link::getId).toList();
        var exits = network.getLinks().values().stream().filter(link -> link.getAllowedModes().contains(mode)
                && BorderEndpointRole.of(link) == BorderEndpointRole.EXIT).map(Link::getId).toList();
        return SpeedyNetworkConnectivity.analyze(network, mode, entrances, exits);
    }

    static Set<Id<Link>> retainedLinks(Network network, String mode) {
        return analyze(network, mode).retainedLinks();
    }

    private static IllegalStateException unreachable(Set<Id<Link>> ids, String role, String mode, String direction) {
        return new IllegalStateException("Unreachable " + role + " links " + ids.stream().sorted().limit(10).toList()
                + " for mode " + mode + "; required direction " + direction
                + " respecting allowed modes and all turn restrictions (" + ids.size() + " invalid endpoints)");
    }
}
