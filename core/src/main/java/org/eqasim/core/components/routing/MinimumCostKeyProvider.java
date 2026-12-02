// Identifies equivalent lower-bound formulas so worker routers can share ALT preprocessing cheaply.
package org.eqasim.core.components.routing;

import org.matsim.core.router.util.TravelDisutility;

/**
 * Optional contract for costs whose minimum-cost formula is known. Equal, immutable
 * keys must imply bitwise-equal minimum costs on every link of the same network.
 * Include every parameter/dependency affecting that formula; return null if unsure.
 * Actual travel times, tolls and person-dependent costs are not cached by this contract.
 * As with ALT itself, topology and lower-bound inputs must stay stable while its
 * preprocessing is in use. Keys describe formulas, not snapshots of link values.
 */
public interface MinimumCostKeyProvider {
    Object minimumCostKey();

    static Object keyOf(TravelDisutility costs) {
        return costs instanceof MinimumCostKeyProvider provider ? provider.minimumCostKey() : null;
    }
}
