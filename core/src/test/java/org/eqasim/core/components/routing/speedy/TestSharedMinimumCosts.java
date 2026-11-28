// Verifies fast preprocessing reuse without mixing cost formulas or mutable worker search state.
package org.eqasim.core.components.routing.speedy;

import static org.junit.Assert.*;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;
import org.eqasim.core.components.routing.MinimumCostKeyProvider;
import org.eqasim.core.components.travel_disutility.EqasimTravelDisutilityFactory;
import org.junit.Test;
import org.matsim.api.core.v01.Coord;
import org.matsim.api.core.v01.Id;
import org.matsim.api.core.v01.network.Link;
import org.matsim.api.core.v01.network.Network;
import org.matsim.api.core.v01.population.Person;
import org.matsim.core.network.NetworkUtils;
import org.matsim.core.router.util.TravelDisutility;
import org.matsim.core.router.util.TravelTime;
import org.matsim.vehicles.Vehicle;

public class TestSharedMinimumCosts {
    private static Network network() {
        var net = NetworkUtils.createNetwork();
        for (int i = 0; i < 4; i++) NetworkUtils.createAndAddNode(net, Id.createNodeId(i), new Coord(i % 2 * 100, i / 2 * 100));
        for (int i = 0; i < 4; i++) for (int j = 0; j < 4; j++) if (i != j)
            NetworkUtils.createAndAddLink(net, Id.createLinkId(i + "_" + j), net.getNodes().get(Id.createNodeId(i)),
                    net.getNodes().get(Id.createNodeId(j)), 100 + i * j, 10, 1000, 1);
        return net;
    }

    private static final class Costs implements TravelDisutility, MinimumCostKeyProvider {
        private final double factor;
        private final Object key;
        private final AtomicInteger calls;
        Costs(double factor, Object key, AtomicInteger calls) { this.factor = factor; this.key = key; this.calls = calls; }
        public Object minimumCostKey() { return key; }
        public double getLinkMinimumTravelDisutility(Link link) { calls.incrementAndGet(); return link.getLength() * factor; }
        public double getLinkTravelDisutility(Link link, double time, Person person, Vehicle vehicle) { return link.getLength() * factor; }
    }

    @Test public void knownFormulasSkipRepeatedNetworkScansButUnknownAndDifferentCostsAreChecked() {
        var net = network(); var factory = new MemoryEfficientSpeedyALTFactory(2); var calls = new AtomicInteger();
        TravelTime time = (l, t, p, v) -> l.getLength() / 10;
        factory.createPathCalculator(net, new Costs(1, "one", calls), time);
        calls.set(0);
        for (int i = 0; i < 48; i++) factory.createPathCalculator(net, new Costs(1, "one", calls), time);
        assertEquals("No minimum-cost evaluation for equivalent worker costs", 0, calls.get());
        factory.createPathCalculator(net, new Costs(1, "another-provider", calls), time);
        assertTrue(calls.get() > 0); // Distinct keys can still share equal verified landmarks.
        assertEquals(1, factory.getStatistics().get(0).landmarkSets());
        calls.set(0);
        factory.createPathCalculator(net, new Costs(1, null, calls), time);
        assertTrue("Unknown formulas keep the full comparison", calls.get() > 0);
        factory.createPathCalculator(net, new Costs(2, "two", calls), time);
        assertEquals("Different bounds must not reuse the first table", 2, factory.getStatistics().get(0).landmarkSets());
    }

    @Test public void parallelWorkersKeepTheirOwnTimesCostsAndSearchQueues() throws Exception {
        var net = network(); var factory = new MemoryEfficientSpeedyALTFactory(2);
        var costs = new EqasimTravelDisutilityFactory((l, p, t, c) -> 0, 0);
        var a = net.getNodes().get(Id.createNodeId(0)); var b = net.getNodes().get(Id.createNodeId(3));
        List<Callable<Boolean>> tasks = new ArrayList<>();
        var first = factory.createPathCalculator(net, costs.createTravelDisutility((l, t, p, v) -> 10), (l, t, p, v) -> 10);
        for (int i = 1; i <= 48; i++) {
            final int duration = i;
            TravelTime time = (l, t, p, v) -> duration;
            tasks.add(() -> {
                var router = factory.createPathCalculator(net, costs.createTravelDisutility(time), time);
                assertNotSame(first, router);
                for (int n = 0; n < 100; n++) {
                    var path = router.calcLeastCostPath(a, b, n * 900, null, null);
                    assertEquals(duration, path.travelTime, 0);
                    assertEquals(duration, path.travelCost, 0);
                }
                return true;
            });
        }
        try (var pool = Executors.newFixedThreadPool(8)) {
            for (var result : pool.invokeAll(tasks)) assertTrue(result.get());
        }
        assertEquals(1, factory.getStatistics().get(0).landmarkSets());
    }

    @Test public void eqasimKeysIncludeDistanceWeightAndRejectCustomDelegatesAndSubclasses() {
        TravelTime a = (l, t, p, v) -> 10, b = (l, t, p, v) -> 100;
        var one = new EqasimTravelDisutilityFactory((l, p, t, c) -> 0, .42, 0, 1);
        var two = new EqasimTravelDisutilityFactory((l, p, t, c) -> 999, .42, .3, 2);
        assertEquals(MinimumCostKeyProvider.keyOf(one.createTravelDisutility(a)), MinimumCostKeyProvider.keyOf(two.createTravelDisutility(b)));
        assertNotEquals(MinimumCostKeyProvider.keyOf(one.createTravelDisutility(a)),
                MinimumCostKeyProvider.keyOf(new EqasimTravelDisutilityFactory((l, p, t, c) -> 0, .5).createTravelDisutility(a)));
        var custom = new org.eqasim.core.components.travel_disutility.EqasimTravelDisutility(new Costs(1, null, new AtomicInteger()), (l, p, t, c) -> 0);
        assertNull(MinimumCostKeyProvider.keyOf(custom));
        var subclass = new org.eqasim.core.components.travel_disutility.EqasimTravelDisutility(
                new org.matsim.core.router.costcalculators.OnlyTimeDependentTravelDisutility(a), (l, p, t, c) -> 0) {
            @Override public double getLinkMinimumTravelDisutility(Link link) { return 999; }
        };
        assertNull(MinimumCostKeyProvider.keyOf(subclass));
    }
}
