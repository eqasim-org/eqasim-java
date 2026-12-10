package org.eqasim.switzerland.ch_cmdp.mode_choice.costs.pt;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import org.matsim.api.core.v01.population.Person;

/**
 * The line subscriptions of a person: the subscriptions of the French residents for a coach line priced by origin and
 * destination (OdFares: "Y02:TANINGES|ANNEMASSE") or for a stretch of a fare by distance (DistanceFares: the TER and the
 * cars Région Express, "TER:&lt;stop id&gt;|&lt;stop id&gt;", the GTFS ids of the places of the stretch, see
 * SwissPtRoutePredictor.place). Written by eqasim-switzerland as the person attribute LineSubscriptionProducts
 * (subscription_lines of utils/gtfs_router/french_subscriptions.py), the lines separated by ";" and what each holds by
 * "|"; "*" or nothing: all of the line. As parse_line_subscriptions in utils/gtfs_router/pricing.py.
 *
 * A leg is covered (free) when its line is held and so are its boarding and alighting labels (places):
 * SwissPtStageCostCalculator.lineCovers.
 */
public final class LineSubscription {
    public static final String ATTRIBUTE = "LineSubscriptionProducts";
    public static final LineSubscription NONE = new LineSubscription(Map.of());

    private static final Map<String, LineSubscription> PARSED = new ConcurrentHashMap<>();

    private final Map<String, Set<String>> lines; // line -> the labels or places held, or null for all of them

    private LineSubscription(Map<String, Set<String>> lines) {
        this.lines = Collections.unmodifiableMap(lines);
    }

    public static LineSubscription parse(String text) {
        if (text == null || text.isBlank()) {
            return NONE;
        }
        Map<String, Set<String>> lines = new LinkedHashMap<>();
        for (String item : text.split(";")) {
            item = item.trim();
            if (item.isEmpty()) {
                continue;
            }
            int colon = item.indexOf(':');
            String line = (colon < 0 ? item : item.substring(0, colon)).trim();
            Set<String> held = new LinkedHashSet<>();
            if (colon >= 0) {
                for (String h : item.substring(colon + 1).split("\\|")) {
                    if (!h.isBlank()) {
                        held.add(h.trim());
                    }
                }
            }
            lines.put(line, held.isEmpty() || held.equals(Set.of("*")) ? null : Collections.unmodifiableSet(held));
        }
        return lines.isEmpty() ? NONE : new LineSubscription(lines);
    }

    /** The line subscriptions of a person (NONE without the attribute). */
    public static LineSubscription of(Person person) {
        Object value = person.getAttributes().getAttribute(ATTRIBUTE);
        return value == null ? NONE : PARSED.computeIfAbsent(value.toString(), LineSubscription::parse);
    }

    public boolean isEmpty() {
        return lines.isEmpty();
    }

    /** Whether the line (or fare) is held, from a to b: both labels (places) held, or the whole line. */
    public boolean covers(String line, String a, String b) {
        if (!lines.containsKey(line)) {
            return false;
        }
        Set<String> held = lines.get(line);
        return held == null || (held.contains(a) && held.contains(b));
    }

    /** line -> the labels or places held (null: all of them). */
    public Map<String, Set<String>> lines() {
        return lines;
    }

    @Override
    public String toString() {
        StringBuilder text = new StringBuilder();
        for (Map.Entry<String, Set<String>> entry : lines.entrySet()) {
            if (text.length() > 0) text.append(';');
            text.append(entry.getKey()).append(':').append(entry.getValue() == null ? "*" : String.join("|", entry.getValue()));
        }
        return text.toString();
    }
}
