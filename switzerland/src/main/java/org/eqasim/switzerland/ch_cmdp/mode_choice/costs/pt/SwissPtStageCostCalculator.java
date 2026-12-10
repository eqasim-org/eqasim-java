package org.eqasim.switzerland.ch_cmdp.mode_choice.costs.pt;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.UnaryOperator;

import org.eqasim.core.simulation.mode_choice.utilities.variables.PersonVariables;
import org.eqasim.switzerland.ch_cmdp.mode_choice.utilities.variables.SwissPtLegVariables;
import org.eqasim.switzerland.ch_cmdp.mode_choice.utilities.variables.SwissPtVariables;

/**
 * The Swiss PT fares: a calculator for each fare network ("None": the rides in no network, priced by distance, or on
 * the SBB tariff for the operators with a tariff factor), and, optionally, the Léman Pass single tickets, the fares by
 * distance (the TER and coaches in France) and the lines priced by origin and destination (Haute-Savoie).
 */
public class SwissPtStageCostCalculator {

    public Map<String, PtStageCostCalculator> priceCalculators = new HashMap<>();

    /** The Léman Pass single tickets, or null: no Léman Pass. */
    private LemanPass lemanPass = null;

    /** The fares by distance (distanceFare of the pricing description), or null: none. */
    private DistanceFares distanceFares = null;

    /**
     * The fare classes of the lines priced by origin and destination (odFares of the pricing description), and those
     * lines with their stops and pairs (od_stops.csv, od_fares.csv), or null: none.
     */
    private Map<String, OdFares.LineClasses> odFareClasses = Map.of();
    private OdFares odFares = null;

    public SwissPtStageCostCalculator(Map<String, PtStageCostCalculator> map){
        this.priceCalculators = map;
    }

    public SwissPtStageCostCalculator(){
    }

    public LemanPass getLemanPass() {
        return lemanPass;
    }

    public void setLemanPass(LemanPass lemanPass) {
        this.lemanPass = lemanPass;
    }

    public DistanceFares getDistanceFares() {
        return distanceFares;
    }

    public void setDistanceFares(DistanceFares distanceFares) {
        this.distanceFares = distanceFares;
    }

    public Map<String, OdFares.LineClasses> getOdFareClasses() {
        return odFareClasses;
    }

    public void setOdFareClasses(Map<String, OdFares.LineClasses> classes) {
        this.odFareClasses = Map.copyOf(classes);
    }

    public OdFares getOdFares() {
        return odFares;
    }

    public void setOdFares(OdFares odFares) {
        this.odFares = odFares;
    }

    /** The calculator of a network, else the distance-based one ("None"). */
    public PtStageCostCalculator calculator(String authority) {
        return priceCalculators.getOrDefault(authority, priceCalculators.get("None"));
    }

    /**
     * Whether a traveller pays half fare whatever the ticket: children from 6 until their 16th birthday (younger ones
     * travel free).
     */
    public static boolean hasChildFare(PersonVariables personVariables) {
        return personVariables.age_a < 16;
    }

    /**
     * Whether the ticket of a network for some legs has the Swiss fares, where the half-fare card holds (_swiss_ticket
     * in eqasim-switzerland, utils/gtfs_router/pricing.py): the same rule as the GA (SwissPtTripCost
     * .withGeneralSubscription), only if none of the legs has a stop abroad, whatever the network (a Unireso ticket
     * Zone 10 + Zone 210 has no half fare).
     */
    public static boolean hasSwissFares(String authority, List<SwissPtLegVariables> legs) {
        return legs.stream().noneMatch(leg -> leg.abroad);
    }

    /**
     * The usual tickets of some legs: their price, whether one is a Unireso ticket abroad, and whether all are tickets
     * of the French local networks (see price).
     */
    private record Tickets(double price, boolean uniresoAbroad, boolean allLocal) {}

    /** The priority above which a network is a French local network (ZonalReader: network priority column). */
    public static final int LOCAL_PRIORITY = 3;

    /** Whether the ticket of an authority is one of a French local network: the priority of its zones on the legs. */
    private static boolean isLocalNetwork(String authority, List<SwissPtLegVariables> group) {
        return group.stream().flatMap(leg -> leg.zones.getOrDefault(authority, List.of()).stream())
                .anyMatch(zone -> zone.getAuthority().getPriority() >= LOCAL_PRIORITY);
    }

    /**
     * The tickets of the legs in no fare network that are all of an operator with a tariff factor (OperatorFares) go with
     * the SBB ticket of the trip, if it has one: one ticket on the sum of their tariff distances, as a Swiss ticket
     * through several companies (_tickets in eqasim-switzerland). Their tariff distance: their km times their factor.
     */
    private Map<String, List<SwissPtLegVariables>> withTariffLegs(Map<String, List<SwissPtLegVariables>> groups) {
        List<SwissPtLegVariables> none = groups.get("None");
        if (none == null || !groups.containsKey("SBB")
                || !(priceCalculators.get("None") instanceof DefaultDistanceBasedCalculator distance)) {
            return groups;
        }
        List<SwissPtLegVariables> sbb = new ArrayList<>(groups.get("SBB"));
        for (SwissPtLegVariables leg : none) {
            Double factor = distance.tariffFactor(leg);
            if (factor == null) {
                return groups;
            }
            sbb.add(leg.withSbbDistance(factor * leg.getNetworkDistance() / 1000.0));
        }
        Map<String, List<SwissPtLegVariables>> merged = new LinkedHashMap<>(groups);
        merged.remove("None");
        merged.put("SBB", sbb);
        return merged;
    }

    /**
     * The price of the usual tickets of some legs, one per network (getPricingStrategy): half fare under 16, or with
     * the half-fare card on the tickets with the Swiss fares (hasSwissFares), then the discounts of the calculators.
     * Rounded to the cent, not capped.
     */
    public double ticketsPrice(List<SwissPtLegVariables> legs, boolean hasHalbtax, PersonVariables personVariables) {
        return tickets(legs, hasHalbtax, personVariables).price();
    }

    private Tickets tickets(List<SwissPtLegVariables> legs, boolean hasHalbtax, PersonVariables personVariables) {
        if (legs.isEmpty()) {
            return new Tickets(0.0, false, true);
        }
        SwissPtVariables trip = new SwissPtVariables();
        legs.forEach(trip::addStage);

        boolean childFare = hasChildFare(personVariables);
        boolean uniresoAbroad = false;
        boolean allLocal = true;
        double price = 0.0;
        for (Map.Entry<String, List<SwissPtLegVariables>> entry : withTariffLegs(trip.getPricingStrategy()).entrySet()) {
            String authority = entry.getKey();
            List<SwissPtLegVariables> group = entry.getValue();
            boolean halfFare = childFare || (hasHalbtax && hasSwissFares(authority, group));
            price += calculator(authority).calculatePrice(authority, group, halfFare, personVariables);
            uniresoAbroad |= lemanPass != null && lemanPass.isAbroadTicket(authority, group);
            allLocal &= isLocalNetwork(authority, group);
        }
        return new Tickets(PtFareRounding.roundToCents(price), uniresoAbroad, allLocal);
    }

    /**
     * The tickets of a trip priced outside the fare networks (od and by_km in Pricing.price of eqasim-switzerland): the
     * legs on a line priced by origin and destination (OdFares), then the legs with a fare by distance (DistanceFares),
     * each run of consecutive legs one ticket. Only the legs still to pay (paid not null) are priced this way, on the
     * whole leg.
     */
    public SpecialTickets specialTickets(List<SwissPtLegVariables> legs, List<SwissPtLegVariables> paid, int age) {
        SpecialTickets tickets = new SpecialTickets();
        if (odFares != null) {
            odFares.prices(legs, age, k -> paid.get(k) != null, tickets);
        }
        if (distanceFares != null) {
            distanceFares.prices(legs, age, k -> paid.get(k) != null && !tickets.covers(k), tickets);
        }
        return tickets;
    }

    /**
     * Whether a line subscription covers a whole leg (line_covering in eqasim-switzerland): a leg of a line priced by
     * origin and destination whose boarding and alighting labels it holds, or a leg with a fare by distance whose first
     * and last stops are places of its stretch. placeOf: the place of a stop (SwissPtRoutePredictor.place).
     */
    public boolean lineCovers(SwissPtLegVariables leg, LineSubscription lines, UnaryOperator<String> placeOf) {
        if (lines == null || lines.isEmpty()) {
            return false;
        }
        if (odFares != null) {
            OdFares.Labels labels = odFares.labels(leg);
            if (labels != null && lines.covers(labels.line(), labels.from(), labels.to())) {
                return true;
            }
        }
        if (distanceFares != null && !leg.stopIds.isEmpty()) {
            DistanceFares.DistanceFare fare = distanceFares.fare(leg);
            if (fare != null && lines.lines().containsKey(fare.name())) {
                String first = placeOf.apply(leg.stopIds.get(0));
                String last = placeOf.apply(leg.stopIds.get(leg.stopIds.size() - 1));
                return lines.covers(fare.name(), first, last);
            }
        }
        return false;
    }

    /**
     * The price of a trip (the free travel already checked), rounded to the cent and not capped (Pricing.price in
     * eqasim-switzerland).
     *
     * legs: the whole legs of the trip; paid: for each of them, the part still to pay with the subscriptions
     * (SwissPtRoutePredictor.uncoveredLegs, the line subscriptions, the GA), null when they cover it.
     *
     * The legs on a line priced by origin and destination and those with a fare by distance are tickets of their own
     * (specialTickets), on the whole leg. The other paid parts get the usual tickets, one per network. Or, with the Léman
     * Pass, a single ticket for some of the legs (bought whole, whatever the subscriptions cover) and the tickets of the
     * others as above, whichever is cheaper; a Léman Pass ticket never splits a ticket by origin and destination or by
     * distance. The Léman Pass price is used as it is, with its own prices for children and youth, but not its reduced
     * price with the half-fare card: a Léman Pass ticket goes abroad, where the half-fare card does not hold
     * (hasSwissFares). 2nd class: the Java model has no 1st class.
     *
     * With the Léman Pass, Unireso only sells the tickets of Zone 10: its zones abroad (the French zones of
     * gtfs_zones.csv) are those of the Léman Pass, so a way of paying with a Unireso ticket abroad is not kept (nor
     * the Unireso discounts, e.g. free travel under 19, on those rides). Only if no Léman Pass ticket fits the trip is
     * the Unireso price kept. A trip whose usual tickets are all of the French local networks (STAR'T, EVA'D, TAC), or
     * that has none (only tickets by origin and destination or by distance), is priced without the Léman Pass.
     */
    public double price(List<SwissPtLegVariables> legs, List<SwissPtLegVariables> paid, boolean hasHalbtax,
            PersonVariables personVariables) {
        if (legs.size() != paid.size()) {
            throw new IllegalArgumentException("One paid part (or null) is needed for each leg");
        }
        SpecialTickets special = specialTickets(legs, paid, personVariables.age_a);
        List<SwissPtLegVariables> rest = new ArrayList<>();
        for (int k = 0; k < paid.size(); k++) {
            if (paid.get(k) != null && !special.covers(k)) {
                rest.add(paid.get(k));
            }
        }
        if (rest.isEmpty() && special.isEmpty()) {
            return 0.0;
        }
        Tickets usual = tickets(rest, hasHalbtax, personVariables);
        double price = PtFareRounding.roundToCents(special.price() + usual.price());
        if (lemanPass == null || usual.allLocal()) {
            return price;
        }

        int n = legs.size();
        double best = usual.uniresoAbroad() ? Double.POSITIVE_INFINITY : price;
        for (LemanPass.Ticket ticket : lemanPass.singleTickets(legs, personVariables.age_a, false, 2)) {
            if (splits(special, ticket.start(), ticket.end(), n)) {
                continue;
            }
            List<SwissPtLegVariables> outside = new ArrayList<>();
            double outsideSpecial = 0.0;
            for (int k = 0; k < n; k++) {
                if (k >= ticket.start() && k < ticket.end()) {
                    continue;
                }
                if (special.startsAt(k)) {
                    outsideSpecial += special.at(k).price();
                }
                if (paid.get(k) != null && !special.covers(k)) {
                    outside.add(paid.get(k));
                }
            }
            Tickets others = tickets(outside, hasHalbtax, personVariables);
            if (!others.uniresoAbroad()) {
                best = Math.min(best, PtFareRounding.roundToCents(ticket.price() + outsideSpecial + others.price()));
            }
        }
        return Double.isFinite(best) ? best : price;
    }

    /**
     * Whether a Léman Pass ticket for the legs start to end (exclusive) would split a ticket by origin and destination
     * or by distance: one that covers a leg at one of its ends and the leg on the other side.
     */
    private static boolean splits(SpecialTickets special, int start, int end, int n) {
        for (int k : new int[] { start - 1, end - 1 }) {
            if (k >= 0 && k < n - 1 && special.covers(k) && special.covers(k + 1) && !special.startsAt(k + 1)) {
                return true;
            }
        }
        return false;
    }

    /** The price of a trip without regional subscriptions (see price). */
    public double price(List<SwissPtLegVariables> legs, boolean hasHalbtax, PersonVariables personVariables) {
        return price(legs, legs, hasHalbtax, personVariables);
    }
}
