package org.eqasim.switzerland.ch_cmdp.mode_choice.costs.pt;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Pattern;

import org.eqasim.switzerland.ch_cmdp.mode_choice.costs.pt.inputs.PtRoutes;

/**
 * The tariff km per km of the operators and lines of the Swiss tariff that count more tariff km than real km (the
 * mountain and narrow-gauge lines: RhB, MGB, MOB...): the operatorFare elements of pricingDescription.xml, as
 * Pricing.tariff_factor in eqasim-switzerland (utils/gtfs_router/pricing.py):
 *
 * <pre>
 * &lt;operatorFare name="RhB Bernina"&gt;
 *     &lt;appliesTo agencies="Rhätische Bahn" routes="^(R19|RE9)$"/&gt;
 *     &lt;tariffKmFactor value="1.9"/&gt;
 * &lt;/operatorFare&gt;
 * </pre>
 *
 * A route gets the first that matches: its agency is one of agencies ("; " between them, any if none), and its name
 * matches the regular expression routes (any if none). So the lines come before their operator. A leg of such a route in
 * no fare network is priced on the SBB distance tariff for its km times the factor (DefaultDistanceBasedCalculator),
 * and with the SBB legs as one ticket on the sum of their tariff km (SwissPtStageCostCalculator).
 */
public final class OperatorFares {
    /** An operatorFare: its name, its agencies (empty: any), its pattern on the route name (null: any), its factor. */
    public record OperatorFare(String name, Set<String> agencies, Pattern routes, double factor) {
        boolean matches(PtRoutes.Route route) {
            return (agencies.isEmpty() || agencies.contains(route.agency()))
                    && (routes == null || routes.matcher(route.name()).find());
        }
    }

    private final List<OperatorFare> fares;
    private final Map<String, Optional<Double>> byRoute = new ConcurrentHashMap<>();

    public OperatorFares(List<OperatorFare> fares) {
        this.fares = List.copyOf(fares);
    }

    public static final OperatorFares NONE = new OperatorFares(new ArrayList<>());

    public boolean isEmpty() {
        return fares.isEmpty();
    }

    public List<OperatorFare> fares() {
        return fares;
    }

    /** The tariff km per km of a route (its first operatorFare), or null: none, or no route. */
    public Double factor(PtRoutes.Route route) {
        if (route == null || fares.isEmpty()) {
            return null;
        }
        return byRoute.computeIfAbsent(route.id(),
                id -> fares.stream().filter(f -> f.matches(route)).map(OperatorFare::factor).findFirst()).orElse(null);
    }
}
