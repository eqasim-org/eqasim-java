package org.eqasim.core.scenario.cutter.network;

import org.matsim.api.core.v01.network.Link;

/** Direction comes from the XML link ID; the borderEndpoint attribute is only a marker. */
enum BorderEndpointRole {
    ENTRANCE, EXIT, ORDINARY;

    static BorderEndpointRole of(Link link) {
        String id = link.getId().toString();
        // Match only the prefix. Original link IDs may contain any number of colons.
        if ((id.startsWith("borderEndpoint:in:") || id.startsWith("borderEndpoint:out:"))
                && BorderEndpointDuplicator.hasReverseDuplicate(link)) return ORDINARY;
        if (id.startsWith("borderEndpoint:in:")) return ENTRANCE;
        if (id.startsWith("borderEndpoint:out:")) return EXIT;
        return ORDINARY;
    }
}
