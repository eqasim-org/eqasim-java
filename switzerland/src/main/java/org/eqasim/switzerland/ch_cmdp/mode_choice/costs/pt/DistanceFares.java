package org.eqasim.switzerland.ch_cmdp.mode_choice.costs.pt;

import java.util.List;
import java.util.Set;
import java.util.function.IntPredicate;
import java.util.regex.Pattern;

import org.eqasim.switzerland.ch_cmdp.mode_choice.costs.pt.inputs.PtRoutes;
import org.eqasim.switzerland.ch_cmdp.mode_choice.utilities.variables.SwissPtLegVariables;

/**
 * Fares by distance, for the legs that no fare network prices well: the TER trains in France and the coaches priced as
 * them (cars Région Express, the X lines). The distanceFare elements of pricingDescription.xml, as
 * utils/gtfs_router/distance_fares.py in eqasim-switzerland:
 *
 * <pre>
 * &lt;distanceFare name="TER" ticket="TER"&gt;
 *     &lt;appliesTo mode="rail" agencies="SNCF VOYAGEURS; ..." box="3.5, 44.0, 7.2, 47.3"/&gt;
 *     &lt;flatRatePrice value="0.819"/&gt;
 *     &lt;pricePerKM value="0.2415"/&gt;
 *     &lt;power2Factor value="-0.00039"/&gt;
 *     &lt;maximumDistance value="200"/&gt;
 *     &lt;childPrice age_max="11" factor="0.5"/&gt;
 * &lt;/distanceFare&gt;
 * </pre>
 *
 * price (CHF) = flatRatePrice + pricePerKM × km + power2Factor × km², km the network distance (at most
 * maximumDistance), times the child factor up to its age. A leg has a fare if none of its stops is in the area of the
 * Swiss fares, all its stops are in box (lon min, lat min, lon max, lat max), and its route matches: its name matches
 * the regular expression routes, or its mode is mode and its agency is one of agencies. The first fare that matches is
 * used. Consecutive legs with a fare are one ticket on their total distance, by the fare of the trains if one of them
 * is a train, else by the first one. No half fare, no 1st class.
 */
public final class DistanceFares {
    public static final String TRAIN_MODE = "rail";

    /** A fare by distance: see the class. */
    public record DistanceFare(String name, String ticket, double a, double b, double c, double maxKm, Pattern routes,
            String mode, Set<String> agencies, double[] box, int childAgeMax, double childFactor) {

        /** The price of a ticket of km for a traveller of an age, rounded to the cent. */
        public double price(double km, int age) {
            km = Math.min(km, maxKm);
            double price = a + b * km + c * km * km;
            if (age <= childAgeMax) {
                price *= childFactor;
            }
            return PtFareRounding.roundToCents(price);
        }

        boolean matches(PtRoutes.Route route) {
            if (routes != null) {
                return routes.matcher(route.name()).find();
            }
            return route.mode().equals(mode) && agencies.contains(route.agency());
        }

        /** Whether all the stops (lon, lat) are in the box (true without a box or without stops). */
        boolean holds(double[][] stopLonLat) {
            if (box == null) {
                return true;
            }
            for (double[] p : stopLonLat) {
                if (!(p[0] >= box[0] && p[1] >= box[1] && p[0] <= box[2] && p[1] <= box[3])) {
                    return false;
                }
            }
            return true;
        }
    }

    private final List<DistanceFare> fares;

    public DistanceFares(List<DistanceFare> fares) {
        this.fares = List.copyOf(fares);
    }

    public List<DistanceFare> fares() {
        return fares;
    }

    /**
     * The fare of a leg (a whole leg: its route, its stops), or null. A leg with a stop in the area of the Swiss fares
     * has the Swiss fares or the Léman Pass; a leg without a route or without its stops located has none.
     */
    public DistanceFare fare(SwissPtLegVariables leg) {
        if (leg.inSwitzerland || leg.route == null || leg.stopLonLat.length == 0) {
            return null;
        }
        for (DistanceFare fare : fares) {
            if (fare.holds(leg.stopLonLat) && fare.matches(leg.route)) {
                return fare;
            }
        }
        return null;
    }

    /**
     * The tickets of the legs of a trip with a fare by distance (see the class), added to tickets: for each one, the
     * index of its first leg, its price and its last leg. priced(k): whether leg k is to be paid.
     */
    public void prices(List<SwissPtLegVariables> legs, int age, IntPredicate priced, SpecialTickets tickets) {
        DistanceFare[] found = new DistanceFare[legs.size()];
        for (int k = 0; k < legs.size(); k++) {
            found[k] = priced.test(k) ? fare(legs.get(k)) : null;
        }
        int k = 0;
        while (k < found.length) {
            if (found[k] == null) {
                k++;
                continue;
            }
            int end = k;
            while (end + 1 < found.length && found[end + 1] != null) {
                end++;
            }
            // the fare of the first train of the group, else of its first leg; on the distance of all its legs
            DistanceFare fare = found[k];
            double km = 0.0;
            for (int i = k; i <= end; i++) {
                km += legs.get(i).getNetworkDistance() / 1000.0;
            }
            for (int i = k; i <= end; i++) {
                if (TRAIN_MODE.equals(legs.get(i).route.mode())) {
                    fare = found[i];
                    break;
                }
            }
            tickets.add(k, end, fare.ticket(), fare.price(km, age));
            k = end + 1;
        }
    }
}
