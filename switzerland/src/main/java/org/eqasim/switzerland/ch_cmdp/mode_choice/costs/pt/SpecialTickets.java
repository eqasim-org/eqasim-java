package org.eqasim.switzerland.ch_cmdp.mode_choice.costs.pt;

import java.util.Map;
import java.util.TreeMap;

/**
 * The tickets of a trip priced outside the fare networks, each for a run of consecutive legs: by origin and destination
 * (OdFares) or by distance (DistanceFares). For each ticket, by the index of its first leg: its last leg, its name and
 * its price (od in Pricing.price of eqasim-switzerland, utils/gtfs_router/pricing.py).
 */
public final class SpecialTickets {
    public record Ticket(int first, int last, String name, double price) {}

    private final Map<Integer, Ticket> tickets = new TreeMap<>();

    void add(int first, int last, String name, double price) {
        tickets.put(first, new Ticket(first, last, name, price));
    }

    public boolean isEmpty() {
        return tickets.isEmpty();
    }

    /** Whether a ticket covers leg k. */
    public boolean covers(int k) {
        for (Ticket t : tickets.values()) {
            if (t.first() <= k && k <= t.last()) {
                return true;
            }
        }
        return false;
    }

    /** Whether a ticket starts at leg k. */
    public boolean startsAt(int k) {
        return tickets.containsKey(k);
    }

    /** The ticket starting at leg k, or null. */
    public Ticket at(int k) {
        return tickets.get(k);
    }

    /** The sum of the prices of all the tickets. */
    public double price() {
        return tickets.values().stream().mapToDouble(Ticket::price).sum();
    }

    public Iterable<Ticket> all() {
        return tickets.values();
    }
}
