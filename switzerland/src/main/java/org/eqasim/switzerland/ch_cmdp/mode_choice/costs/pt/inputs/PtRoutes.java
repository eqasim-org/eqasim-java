package org.eqasim.switzerland.ch_cmdp.mode_choice.costs.pt.inputs;

import java.io.IOException;
import java.net.URL;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

/**
 * The routes of the GTFS feed as eqasim-switzerland sees them (the routes of utils/gtfs_router/feed.py): for each
 * route_id, the name of its line (short name, else long name, else id), its mode (rail, bus, tram...: mode_of of the
 * GTFS route_type) and the name of its agency. The fares by operator (operatorFare) and by distance (distanceFare) of
 * pricingDescription.xml are matched on them. The transit lines of the MATSim schedule have the route_id as their id.
 *
 * Read from pt_routes.csv (ptRoutesPath of the ptPricing module: route_id, name, mode, agency). Without it (EMPTY), no
 * leg has a route, and these fares do not apply.
 */
public final class PtRoutes {
    private static final Logger LOG = LogManager.getLogger(PtRoutes.class);

    public static final List<String> COLUMNS = List.of("route_id", "name", "mode", "agency");
    public static final PtRoutes EMPTY = new PtRoutes(Map.of());

    /** A route of the feed: its id, the name of its line, its mode and the name of its agency. */
    public record Route(String id, String name, String mode, String agency) {}

    private final Map<String, Route> routes;

    public PtRoutes(Map<String, Route> routes) {
        this.routes = Map.copyOf(routes);
    }

    /** The route of a route_id (the id of a transit line of the schedule), or null. */
    public Route get(String routeId) {
        return routeId == null ? null : routes.get(routeId);
    }

    public int size() {
        return routes.size();
    }

    public static PtRoutes read(URL url) throws IOException {
        Map<String, Route> routes = new HashMap<>();
        CsvTable.read(url, COLUMNS, row -> {
            String id = row.get("route_id");
            if (!id.isEmpty()) {
                routes.putIfAbsent(id, new Route(id, row.get("name"), row.get("mode"), row.get("agency")));
            }
        });
        LOG.info("PT routes: {} routes in {}", routes.size(), url);
        return new PtRoutes(routes);
    }
}
