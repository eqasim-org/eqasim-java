package org.eqasim.switzerland.ch_cmdp.routing.tolls;

import com.google.inject.Inject;
import com.google.inject.Singleton;
import java.util.Collection;
import java.util.HashSet;
import java.util.Set;
import java.util.BitSet;
import org.matsim.api.core.v01.Id;
import org.matsim.api.core.v01.network.Link;
import org.matsim.api.core.v01.network.Network;

/** One immutable border-link index per simulation, shared by all car/truck routing workers. */
@Singleton
public final class borderCrossingLinks {
    public static final double DISUTILITY_SECONDS = 3 * 60.0;
    private final Set<Id<Link>> linkIds;
    private final BitSet linkIndices;

    @Inject public borderCrossingLinks(Network network) { this(network.getLinks().values()); }

    public borderCrossingLinks(Collection<? extends Link> links) {
        var ids = new HashSet<Id<Link>>();
        for (var link : links) {
            Object value = link.getAttributes().getAttribute("ch_border_crossing");
            if (Boolean.TRUE.equals(value) || value instanceof String text && Boolean.parseBoolean(text))
                ids.add(link.getId());
        }
        linkIds = Set.copyOf(ids);
        linkIndices = new BitSet();
        for (var id : ids) linkIndices.set(id.index());
    }

    public Set<Id<Link>> getLinkIds() { return linkIds; }

    public double getDisutility(Link link) {
        // Typed IDs have the same index in filtered networks and restriction copies.
        // The private bitset is populated once, then safely shared read-only.
        return linkIndices.get(link.getId().index()) ? DISUTILITY_SECONDS : 0.0;
    }
}
