package org.eqasim.switzerland.ch_cmdp.mode_choice.costs.pt;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.IntPredicate;

import org.eqasim.switzerland.ch_cmdp.mode_choice.utilities.variables.SwissPtLegVariables;

/**
 * Fares by origin and destination on a line: the price of a leg is read from a table of its line, by the stops where it
 * boards and alights, rather than from the zones it crosses. The cars Région Haute-Savoie and line 271 (data/pt_pricing/
 * haute_savoie.py in eqasim-switzerland), as utils/gtfs_router/od_fares.py:
 *
 * <ul>
 * <li>the odFares elements of pricingDescription.xml: one per line, with its ticket name and the highest age of the
 * child price, each with the prices of its fare classes (the ticket of a class, if given, instead of the line's);</li>
 * <li>od_stops.csv (route_id, line, stop_id, label): the label of each stop of each route of the lines ("*": a line
 * priced the same everywhere);</li>
 * <li>od_fares.csv (line, from_label, to_label, fare_class): the class of each pair of labels, both ways.</li>
 * </ul>
 *
 * Each leg on these lines is a ticket of its own, at the full price (no half fare with the Swiss card), or at the child
 * price up to the childAgeMax of the line where the class has one. Legs on the same line one after the other are one
 * ticket, from the first boarding to the last alighting. A leg whose stops or pair of labels the table does not have is
 * priced as usual.
 */
public final class OdFares {
    public static final List<String> STOPS_COLUMNS = List.of("route_id", "line", "stop_id", "label");
    public static final List<String> FARES_COLUMNS = List.of("line", "from_label", "to_label", "fare_class");

    /** The fare of a class: its ticket, its price and its child price (NaN: none), in CHF. */
    public record OdFare(String fareClass, String ticket, double price, double childPrice) {}

    /** The fare classes of a line (an odFares element): the highest age of the child price, and the classes by id. */
    public record LineClasses(int childAgeMax, Map<String, OdFare> classes) {}

    /** Where a leg boards and alights on a line: the line and the two labels. */
    public record Labels(String line, String from, String to) {}

    private final Map<String, String> lineOfRoute = new HashMap<>();
    private final Map<String, String> labelOfStop = new HashMap<>();   // route_id + "|" + stop_id -> label
    private final Map<String, Integer> childAgeMax = new HashMap<>();
    private final Map<String, OdFare> fares = new HashMap<>();         // line + "|" + from + "|" + to -> fare

    /**
     * classes: the odFares of pricingDescription.xml by line; stops, cells: the rows of od_stops.csv (route_id, line,
     * stop_id, label) and od_fares.csv (line, from_label, to_label, fare_class). The pairs whose class has no price are
     * left out (priced as usual).
     */
    public OdFares(Map<String, LineClasses> classes, List<String[]> stops, List<String[]> cells) {
        for (String[] s : stops) {
            lineOfRoute.put(s[0], s[1]);
            labelOfStop.put(s[0] + "|" + s[2], s[3]);
        }
        classes.forEach((line, c) -> childAgeMax.put(line, c.childAgeMax()));
        for (String[] c : cells) {
            LineClasses line = classes.get(c[0]);
            OdFare fare = line == null ? null : line.classes().get(c[3]);
            if (fare != null) {
                fares.put(c[0] + "|" + c[1] + "|" + c[2], fare);
            }
        }
    }

    /** The line of a route (route_id), or null. */
    public String lineOf(String routeId) {
        return routeId == null ? null : lineOfRoute.get(routeId);
    }

    /** The line and labels where a whole leg boards and alights, or null: not on these lines, or a stop without a label. */
    public Labels labels(SwissPtLegVariables leg) {
        String line = lineOf(leg.routeId);
        if (line == null) {
            return null;
        }
        String first = leg.stopIds.isEmpty() ? leg.fromNode : leg.stopIds.get(0);
        String last = leg.stopIds.isEmpty() ? leg.toNode : leg.stopIds.get(leg.stopIds.size() - 1);
        String a = labelOfStop.get(leg.routeId + "|" + first);
        String b = labelOfStop.get(leg.routeId + "|" + last);
        return a != null && b != null ? new Labels(line, a, b) : null;
    }

    private double price(String line, OdFare fare, int age) {
        boolean child = age <= childAgeMax.getOrDefault(line, -1) && !Double.isNaN(fare.childPrice());
        return child ? fare.childPrice() : fare.price();
    }

    /**
     * The tickets of the legs of a trip on these lines, added to tickets. Consecutive legs on the same line are one
     * ticket. priced(k): whether leg k is to be paid.
     */
    public void prices(List<SwissPtLegVariables> legs, int age, IntPredicate priced, SpecialTickets tickets) {
        Labels[] found = new Labels[legs.size()];
        for (int k = 0; k < legs.size(); k++) {
            found[k] = priced.test(k) ? labels(legs.get(k)) : null;
        }
        int k = 0;
        while (k < found.length) {
            if (found[k] == null) {
                k++;
                continue;
            }
            String line = found[k].line();
            String b = found[k].to();
            int end = k;
            while (end + 1 < found.length && found[end + 1] != null && found[end + 1].line().equals(line)) {
                end++;
                b = found[end].to();
            }
            OdFare fare = fares.get(line + "|" + found[k].from() + "|" + b);
            if (fare != null) {
                tickets.add(k, end, fare.ticket(), price(line, fare, age));
            }
            k = end + 1;
        }
    }
}
