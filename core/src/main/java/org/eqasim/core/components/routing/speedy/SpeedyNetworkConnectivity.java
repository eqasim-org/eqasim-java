package org.eqasim.core.components.routing.speedy;

import java.util.Arrays;
import java.util.Collection;
import java.util.HashSet;
import java.util.Set;

import org.matsim.api.core.v01.Id;
import org.matsim.api.core.v01.network.Link;
import org.matsim.api.core.v01.network.Network;
import org.matsim.core.network.NetworkUtils;
import org.matsim.core.network.algorithms.TransportModeNetworkFilter;
import org.matsim.core.network.turnRestrictions.DisallowedNextLinksUtils;

/** Connectivity in the router's state graph, including complete multi-link turn restrictions. */
public final class SpeedyNetworkConnectivity {
    private SpeedyNetworkConnectivity() { }

    public record Result(Set<Id<Link>> coreLinks, Set<Id<Link>> referenceLinks, Set<Id<Link>> retainedLinks,
            Set<Id<Link>> unreachableSources, Set<Id<Link>> unreachableSinks) { }

    /**
     * Keep the largest ordinary strongly connected component and legal source-to-core /
     * core-to-sink corridors. Source/sink links are endpoints, never shortcuts through the core.
     * Work is linear in the expanded graph; no router or per-terminal path search is needed.
     */
    public static Result analyze(Network network, String mode, Collection<Id<Link>> sources,
            Collection<Id<Link>> sinks) {
        Network filtered = NetworkUtils.createNetwork();
        new TransportModeNetworkFilter(network).filter(filtered, Set.of(mode));
        // Cutting can leave sequences referring to removed links. Clean only the private copy.
        DisallowedNextLinksUtils.clean(filtered);
        SpeedyGraph graph = SpeedyGraphBuilder.build(filtered, mode);
        Set<Id<Link>> terminals = new HashSet<>(sources);
        terminals.addAll(sinks);
        boolean[] ordinary = new boolean[graph.linkCount];
        for (int i = 0; i < ordinary.length; i++) ordinary[i] = !terminals.contains(graph.getLink(i).getId());
        boolean[] core = largestComponent(graph, ordinary);
        int[] queue = new int[graph.nodeCount];
        boolean[] fromCore = core.clone(), toCore = core.clone();
        traverse(graph, ordinary, fromCore, false, queue);
        traverse(graph, ordinary, toCore, true, queue);

        Set<Id<Link>> badSources = new HashSet<>(), badSinks = new HashSet<>();
        boolean[] fromSources = new boolean[graph.nodeCount], toSinks = new boolean[graph.nodeCount];
        for (Id<Link> id : sources) {
            Link link = requireLink(filtered, id, mode);
            int start = graph.getStartNodeIndex(link);
            if (!toCore[start]) badSources.add(id);
            else fromSources[start] = true;
        }
        for (Id<Link> id : sinks) {
            Link link = requireLink(filtered, id, mode);
            boolean reachable = false;
            int state = graph.getNodeIndex(link.getFromNode());
            while (state >= 0) {
                // Test the final transition too: reaching the stop/junction alone is insufficient.
                if (fromCore[state] && graph.canEnterLink(state, link)) {
                    toSinks[state] = true;
                    reachable = true;
                }
                state = graph.hasTurnRestrictions() ? graph.getNextEquivalentNode(state) : -1;
            }
            if (!reachable) badSinks.add(id);
        }
        traverse(graph, ordinary, fromSources, false, queue);
        traverse(graph, ordinary, toSinks, true, queue);

        Set<Id<Link>> coreLinks = new HashSet<>(), unsafeReferences = new HashSet<>(), retained = new HashSet<>();
        var edges = graph.getOutLinkIterator();
        for (int from = 0; from < graph.nodeCount; from++) {
            edges.reset(from);
            while (edges.next()) {
                if (!ordinary[edges.getLinkIndex()]) continue;
                int to = edges.getToNodeIndex();
                Id<Link> id = graph.getLink(edges.getLinkIndex()).getId();
                if (!core[to] || to != graph.getStartNodeIndex(graph.getLink(edges.getLinkIndex()))) unsafeReferences.add(id);
                if (core[from] && core[to]) coreLinks.add(id);
                // Intersect in routing-state space BEFORE projecting back to physical links.
                // Projecting first would forget turn history and reintroduce illegal corridors.
                if ((core[from] && core[to]) || (fromSources[from] && toCore[to])
                        || (fromCore[from] && toSinks[to])) retained.add(id);
            }
        }
        sources.stream().filter(id -> !badSources.contains(id)).forEach(retained::add);
        sinks.stream().filter(id -> !badSinks.contains(id)).forEach(retained::add);
        // Joining independent paths at a reference must not discard a pending restriction history.
        // Every legal approach must finish in exactly the router's departure state for that link.
        Set<Id<Link>> references = new HashSet<>(coreLinks);
        references.removeAll(unsafeReferences);
        return new Result(Set.copyOf(coreLinks), Set.copyOf(references), Set.copyOf(retained),
                Set.copyOf(badSources), Set.copyOf(badSinks));
    }

    private static Link requireLink(Network network, Id<Link> id, String mode) {
        Link link = network.getLinks().get(id);
        if (link == null) throw new IllegalArgumentException("Endpoint link " + id + " is missing or does not allow mode " + mode);
        return link;
    }

    /** Iterative Kosaraju avoids Java recursion limits on national networks. */
    private static boolean[] largestComponent(SpeedyGraph graph, boolean[] ordinary) {
        int n = graph.nodeCount;
        boolean[] seen = new boolean[n];
        int[] nodes = new int[n], nextEdges = new int[n], order = new int[n];
        int finished = 0;
        for (int seed = 0; seed < n; seed++) {
            if (seen[seed]) continue;
            int top = 0;
            nodes[0] = seed; nextEdges[0] = graph.getFirstOutLinkIndex(seed); seen[seed] = true;
            while (top >= 0) {
                int edge = nextEdges[top];
                if (edge < 0) { order[finished++] = nodes[top--]; continue; }
                nextEdges[top] = graph.getNextOutLinkIndex(edge);
                if (!ordinary[edge]) continue;
                // The edge cursor already identifies its destination without another adjacency scan.
                // Destination lookup is shared with the routing graph's compact storage.
                int to = graph.getToNodeIndex(edge);
                if (!seen[to]) {
                    seen[to] = true; nodes[++top] = to; nextEdges[top] = graph.getFirstOutLinkIndex(to);
                }
            }
        }
        int[] component = new int[n]; Arrays.fill(component, -1);
        int count = 0;
        var incoming = graph.getInLinkIterator();
        for (int i = finished - 1; i >= 0; i--) {
            int seed = order[i];
            if (component[seed] >= 0) continue;
            int read = 0, size = 1; nodes[0] = seed; component[seed] = count;
            while (read < size) {
                incoming.reset(nodes[read++]);
                while (incoming.next()) {
                    if (!ordinary[incoming.getLinkIndex()]) continue;
                    int from = incoming.getFromNodeIndex();
                    if (component[from] < 0) { component[from] = count; nodes[size++] = from; }
                }
            }
            count++;
        }
        int[] internalEdges = new int[count];
        for (int i = 0; i < graph.linkCount; i++) {
            int c = component[graph.getFromNodeIndex(i)];
            if (ordinary[i] && c == component[graph.getToNodeIndex(i)]) internalEdges[c]++;
        }
        int largest = -1;
        for (int i = 0; i < count; i++) if (internalEdges[i] > (largest < 0 ? 0 : internalEdges[largest])) largest = i;
        boolean[] core = new boolean[n];
        for (int i = 0; i < n; i++) core[i] = largest >= 0 && component[i] == largest;
        return core;
    }

    private static void traverse(SpeedyGraph graph, boolean[] ordinary, boolean[] visited,
            boolean backwards, int[] queue) {
        int read = 0, size = 0;
        for (int i = 0; i < visited.length; i++) if (visited[i]) queue[size++] = i;
        var edges = backwards ? graph.getInLinkIterator() : graph.getOutLinkIterator();
        while (read < size) {
            edges.reset(queue[read++]);
            while (edges.next()) {
                if (!ordinary[edges.getLinkIndex()]) continue;
                int next = backwards ? edges.getFromNodeIndex() : edges.getToNodeIndex();
                if (!visited[next]) { visited[next] = true; queue[size++] = next; }
            }
        }
    }
}
