package org.eqasim.switzerland.ch_cmdp.mode_choice.utilities.variables;

import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.function.Predicate;
import java.util.regex.Pattern;

import org.eqasim.core.simulation.mode_choice.utilities.variables.BaseVariables;
import org.eqasim.switzerland.ch_cmdp.mode_choice.costs.pt.inputs.PtRoutes;
import org.eqasim.switzerland.ch_cmdp.mode_choice.costs.pt.inputs.Zone;

public class SwissPtLegVariables implements BaseVariables {

    public Map<String, List<Zone>> zones;
    public double    departureTime;
    public double    arrivalTime;
    public double    sbbDistance;
    public double    networkDistance;
    public String    fromNode;
    public String    toNode;
    public String    fromNodeName;
    public String    toNodeName;

    /**
     * The stops of the leg in driving direction (from boarding to alighting), the zones of each one (all its fare
     * networks) and the distance travelled from the boarding stop to it in metres: what the regional subscriptions
     * are compared with (SwissPtRoutePredictor.uncoveredPart). Empty when unknown: the leg is then never covered.
     */
    public List<String>               stopIds          = List.of();
    public List<Collection<Zone>>     stopZones        = List.of();
    public double[]                   stopDistances_m  = new double[0];

    /** The transit mode of the route (rail, bus, tram...), empty if unknown. */
    public String    mode           = "";

    /**
     * The GTFS route of the leg: routeId, the id of its transit line (the route_id of the feed), null if unknown; route,
     * its name, mode and agency from pt_routes.csv (PtRoutes), null without them. The fares by operator, by distance and
     * by origin and destination are found from them (OperatorFares, DistanceFares, OdFares).
     */
    public String          routeId = null;
    public PtRoutes.Route  route   = null;

    /** The position of each stop of stopIds, as (longitude, latitude) in WGS84: the box of a DistanceFare. */
    public double[][]      stopLonLat = new double[0][];

    /**
     * Whether a stop of the leg is in the area of the Swiss fares, and whether one is outside: the half-fare card only
     * holds on the tickets with the Swiss fares (SwissPtStageCostCalculator.hasSwissFares). The predictor locates the
     * stops with the 'in switzerland' column of gtfs_zones.csv (locate); without it, by their ids (SWISS_STOP). Without
     * the stops, the leg is taken to be in Switzerland.
     */
    public boolean   inSwitzerland  = true;
    public boolean   abroad         = false;

    /**
     * The stops in Switzerland by their id, only for the inputs that do not locate the stops (gtfs_zones.csv without
     * the 'in switzerland' column): the Swiss stops (8501008, 8501008:0:3, Parent8501008), the SLOIDs of at most 6
     * digits (ch:1:sloid:1008:0:3; the stops abroad of the Swiss feed have 7: ch:1:sloid:1400001 is Évian-les-Bains),
     * and the Swiss stations in the French feed (StopPoint:OCETrain:::TER-85162735).
     */
    public static final Pattern SWISS_STOP = Pattern.compile("^(?:Parent)?85\\d{5}(?::|$)|^(?:Parent)?ch:1:sloid:\\d{1,6}(?!\\d)|^StopPoint:OCE\\w*:::\\w*-85\\d{6}$");

    public static boolean isSwissStop(String stopId) {
        return SWISS_STOP.matcher(stopId).find();
    }

    /** Sets inSwitzerland and abroad from where each stop of the leg is (isSwiss: by its id). */
    public void locate(Predicate<String> isSwiss) {
        if (!stopIds.isEmpty()) {
            this.inSwitzerland = stopIds.stream().anyMatch(isSwiss);
            this.abroad = !stopIds.stream().allMatch(isSwiss);
        }
    }

    public SwissPtLegVariables(Map<String, List<Zone>> visitedZones, double departureTime, double arrivalTime, double networkDistance, double sbbDistance, String fromNode, String toNode, String fromNodeName, String toNodeName,
            List<String> stopIds, List<Collection<Zone>> stopZones, double[] stopDistances_m) {
        this(visitedZones, departureTime, arrivalTime, networkDistance, sbbDistance, fromNode, toNode, fromNodeName, toNodeName);
        if (stopIds.size() != stopZones.size() || stopIds.size() != stopDistances_m.length) {
            throw new IllegalArgumentException("One zone list and one distance are needed for each stop of the leg");
        }
        this.stopIds         = List.copyOf(stopIds);
        this.stopZones       = List.copyOf(stopZones);
        this.stopDistances_m = stopDistances_m.clone();
        locate(SwissPtLegVariables::isSwissStop);
    }

    public SwissPtLegVariables(Map<String, List<Zone>> visitedZones, double departureTime, double arrivalTime, double networkDistance, double sbbDistance, String fromNode, String toNode, String fromNodeName, String toNodeName) {
		this.departureTime = departureTime;
		this.arrivalTime   = arrivalTime;
        this.sbbDistance   = sbbDistance;
        this.fromNode      = fromNode;
        this.toNode        = toNode;
        this.fromNodeName  = fromNodeName;
        this.toNodeName    = toNodeName;
        this.networkDistance = networkDistance;

        this.zones = visitedZones;
	}

    public double getDepartureTime() {
        return departureTime;
    }

    public double getArrivalTime() {
        return arrivalTime;
    }

    public double getSbbDistance() {
        return sbbDistance;
    }

    public double getNetworkDistance() {
        return networkDistance;
    }

    public Map<String, List<Zone>> getZones() {
        return this.zones;
    }

    /**
     * A copy of the leg with another SBB tariff distance (km), all else shared: the legs of an operator with a tariff
     * factor priced with the SBB legs, on their tariff km (SwissPtStageCostCalculator).
     */
    public SwissPtLegVariables withSbbDistance(double sbbDistance_km) {
        SwissPtLegVariables copy = new SwissPtLegVariables(zones, departureTime, arrivalTime, networkDistance,
                sbbDistance_km, fromNode, toNode, fromNodeName, toNodeName);
        copy.stopIds = stopIds;
        copy.stopZones = stopZones;
        copy.stopDistances_m = stopDistances_m;
        copy.mode = mode;
        copy.inSwitzerland = inSwitzerland;
        copy.abroad = abroad;
        copy.routeId = routeId;
        copy.route = route;
        copy.stopLonLat = stopLonLat;
        return copy;
    }

    @Override
    public String toString() {
        return "Leg info: " +
                "zones=" + this.zones +
                ", from=" + this.fromNode +
                ", to=" + this.toNode +
                ", departureTime=" + this.departureTime +
                ", arrivalTime=" + this.arrivalTime +
                ", distance=" + this.networkDistance +
                ", sbbDistance=" + this.sbbDistance +
                ".";
    }
        
}
