package org.eqasim.core.scenario.cutter.network;

import java.util.Set;

import org.matsim.api.core.v01.Id;
import org.matsim.api.core.v01.network.Link;
import org.matsim.api.core.v01.network.Network;
import org.matsim.core.network.NetworkUtils;
import org.matsim.utils.objectattributes.attributable.AttributesUtils;

/** Add deliberately slow reverse car links so cut networks support standard MATSim connectivity checks. */
public final class BorderEndpointDuplicator {
    public static final String DUPLICATE_OF = "borderEndpointDuplicateOf";
    private BorderEndpointDuplicator() { }

    public static boolean isConnector(Link link) {
        String id = link.getId().toString();
        return link.getAllowedModes().contains("car")
                && (id.startsWith("borderEndpoint:in:") || id.startsWith("borderEndpoint:out:"));
    }

    public static Id<Link> duplicateId(Link original) {
        return Id.createLinkId("duplicate:" + original.getId());
    }

    static boolean hasReverseDuplicate(Link original) {
        Link reverse = original.getToNode().getOutLinks().get(duplicateId(original));
        return reverse != null && reverse.getToNode().getId().equals(original.getFromNode().getId())
                && original.getId().toString().equals(reverse.getAttributes().getAttribute(DUPLICATE_OF))
                && reverse.getAllowedModes().equals(original.getAllowedModes());
    }

    /** Safe to repeat on an already-cut network; original links and activity attachments remain unchanged. */
    public static int run(Network network) {
        var originals = network.getLinks().values().stream().filter(BorderEndpointDuplicator::isConnector).toList();
        // Check ID collisions before creating anything.
        for (Link original : originals) {
            if (network.getLinks().containsKey(duplicateId(original)) && !hasReverseDuplicate(original)) {
                throw new IllegalStateException("Cannot duplicate border connector " + original.getId()
                        + ": ID " + duplicateId(original) + " already belongs to a different link");
            }
        }
        int added = 0;
        for (Link original : originals) {
            if (hasReverseDuplicate(original)) continue;
            Link reverse = network.getFactory().createLink(duplicateId(original), original.getToNode(), original.getFromNode());
            reverse.setLength(original.getLength()); reverse.setNumberOfLanes(original.getNumberOfLanes());
            reverse.setAllowedModes(Set.copyOf(original.getAllowedModes()));
            AttributesUtils.copyAttributesFromTo(original, reverse);
            // Original turn sequences start at the opposite junction and are invalid on a reversed link.
            NetworkUtils.removeDisallowedNextLinks(reverse);
            reverse.getAttributes().putAttribute(DUPLICATE_OF, original.getId().toString());
            reverse.setFreespeed(1.0); reverse.setCapacity(network.getCapacityPeriod() / 3600.0);
            network.addLink(reverse); added++;
        }
        return added;
    }

    /** A retained connector must keep its reverse partner, including when preserving existing routes. */
    static void retainPairs(Network network, Set<Id<Link>> retained) {
        for (Link original : network.getLinks().values()) {
            if (isConnector(original) && hasReverseDuplicate(original)
                    && (retained.contains(original.getId()) || retained.contains(duplicateId(original)))) {
                retained.add(original.getId()); retained.add(duplicateId(original));
            }
        }
    }
}
