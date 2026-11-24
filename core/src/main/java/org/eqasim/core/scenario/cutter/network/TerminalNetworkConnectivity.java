package org.eqasim.core.scenario.cutter.network;

import java.util.ArrayDeque;
import java.util.Collection;
import java.util.HashSet;
import java.util.Set;

import org.matsim.api.core.v01.Id;
import org.matsim.api.core.v01.network.Link;
import org.matsim.api.core.v01.network.Network;
import org.matsim.api.core.v01.network.Node;
import org.matsim.core.network.NetworkUtils;
import org.matsim.core.network.algorithms.TransportModeNetworkFilter;

/** Retain directed terminal corridors without weakening ordinary-core connectivity or adding modes. */
final class TerminalNetworkConnectivity {
    private TerminalNetworkConnectivity() { }

    static Network ordinaryCore(Network network, String mode) {
        Network core = NetworkUtils.createNetwork();
        new TransportModeNetworkFilter(network).filter(core, Set.of(mode));
        core.getLinks().values().stream().filter(link -> BorderEndpointRole.of(link) != BorderEndpointRole.ORDINARY)
                .map(Link::getId).toList().forEach(core::removeLink);
        NetworkUtils.cleanNetwork(core, Set.of(mode));
        // MATSim's mode cleaner can leave isolated nodes after removing terminal links.
        Set<Id<Node>> used = new HashSet<>();
        core.getLinks().values().forEach(link -> { used.add(link.getFromNode().getId()); used.add(link.getToNode().getId()); });
        core.getNodes().keySet().stream().filter(id -> !used.contains(id)).toList().forEach(core::removeNode);
        return core;
    }

    static Set<Id<Link>> retainedLinks(Network network, Network core, String mode) {
        Set<Id<Link>> retained = new HashSet<>(core.getLinks().keySet());
        var terminals = network.getLinks().values().stream().filter(link -> link.getAllowedModes().contains(mode)
                && BorderEndpointRole.of(link) != BorderEndpointRole.ORDINARY).toList();
        if (terminals.isEmpty()) return retained;
        if (core.getLinks().isEmpty()) {
            throw new IllegalStateException("No ordinary connected core for mode " + mode
                    + "; cannot connect terminal " + terminals.getFirst().getId());
        }
        Set<Id<Node>> fromCore = traverse(network, mode, core.getNodes().keySet(), false, null, null);
        Set<Id<Node>> toCore = traverse(network, mode, core.getNodes().keySet(), true, null, null);
        Set<Id<Node>> entrances = new HashSet<>(), exits = new HashSet<>();
        for (Link terminal : terminals) {
            boolean entrance = BorderEndpointRole.of(terminal) == BorderEndpointRole.ENTRANCE;
            Id<Node> anchor = entrance ? terminal.getToNode().getId() : terminal.getFromNode().getId();
            if (!(entrance ? toCore : fromCore).contains(anchor)) {
                throw new IllegalStateException("Unreachable " + BorderEndpointRole.of(terminal) + " link "
                        + terminal.getId() + " for mode " + mode + "; required direction "
                        + (entrance ? "connector -> ordinary core" : "ordinary core -> connector"));
            }
            (entrance ? entrances : exits).add(anchor);
            retained.add(terminal.getId());
        }
        // Union all entrance/exit searches so the work is linear, even with many terminals.
        traverse(network, mode, entrances, false, toCore, retained);
        traverse(network, mode, exits, true, fromCore, retained);
        return retained;
    }

    private static Set<Id<Node>> traverse(Network network, String mode, Collection<Id<Node>> seeds,
            boolean backwards, Set<Id<Node>> allowedNodes, Set<Id<Link>> retained) {
        Set<Id<Node>> visited = new HashSet<>(seeds);
        var queue = new ArrayDeque<Node>();
        seeds.forEach(id -> queue.add(network.getNodes().get(id)));
        while (!queue.isEmpty()) {
            Node node = queue.removeFirst();
            var links = backwards ? node.getInLinks() : node.getOutLinks();
            for (Link link : links.values()) {
                if (!link.getAllowedModes().contains(mode) || BorderEndpointRole.of(link) != BorderEndpointRole.ORDINARY) continue;
                Node next = backwards ? link.getFromNode() : link.getToNode();
                if (allowedNodes != null && !allowedNodes.contains(next.getId())) continue;
                if (retained != null) retained.add(link.getId());
                if (visited.add(next.getId())) queue.addLast(next);
            }
        }
        return visited;
    }
}
