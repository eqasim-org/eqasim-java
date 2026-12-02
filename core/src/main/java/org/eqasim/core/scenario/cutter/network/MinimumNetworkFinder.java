package org.eqasim.core.scenario.cutter.network;

import java.util.Collections;
import java.util.HashSet;
import java.util.Iterator;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.atomic.AtomicReference;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.eqasim.core.misc.ParallelProgress;
import org.eqasim.core.components.routing.speedy.MemoryEfficientSpeedyALTFactory;
import org.eqasim.core.scenario.cutter.extent.ScenarioExtent;
import org.matsim.api.core.v01.Coord;
import org.matsim.api.core.v01.Id;
import org.matsim.api.core.v01.TransportMode;
import org.matsim.api.core.v01.network.Link;
import org.matsim.api.core.v01.network.Network;
import org.matsim.core.network.NetworkUtils;
import org.matsim.core.network.algorithms.TransportModeNetworkFilter;
import org.matsim.core.network.turnRestrictions.DisallowedNextLinksUtils;
import org.matsim.core.router.costcalculators.OnlyTimeDependentTravelDisutility;
import org.matsim.core.router.util.LeastCostPathCalculator;
import org.matsim.core.router.util.LeastCostPathCalculatorFactory;
import org.matsim.core.trafficmonitoring.FreeSpeedTravelTime;
import org.matsim.core.utils.geometry.CoordUtils;
import org.matsim.vehicles.Vehicle;
import org.matsim.vehicles.VehicleUtils;

public class MinimumNetworkFinder {
    private static final Logger LOG = LogManager.getLogger(MinimumNetworkFinder.class);
    private Link referenceLink;
    private String referenceMode;
    private Set<Id<Link>> referenceConnections = Set.of();
    private final Coord interiorPoint;
    private final RoadNetwork network;
    private final int numberOfThreads;
    private final int batchSize;

    public MinimumNetworkFinder(ScenarioExtent extent, RoadNetwork network, int numberOfThreads, int batchSize) {
        if (numberOfThreads < 1 || batchSize < 1) throw new IllegalArgumentException("Threads and batch size must be positive");
        this.network = network;
        this.numberOfThreads = numberOfThreads;
        this.interiorPoint = extent.getInteriorPoint();
        this.batchSize = batchSize;
    }

    public Set<Id<Link>> run(Set<Id<Link>> linkIds) throws InterruptedException {
        return run(linkIds, TransportMode.car);
    }

    public Set<Id<Link>> run(Set<Id<Link>> linkIds, String mode) throws InterruptedException {
        if (linkIds.isEmpty()) return Set.of();
        for (Id<Link> id : linkIds) {
            Link link = network.getLinks().get(id);
            if (link == null || !link.getAllowedModes().contains(mode)) {
                throw new IllegalArgumentException("Required link " + id + " is missing or does not allow mode " + mode);
            }
        }
        referenceLinkShouldContainMode(mode);
        // A vehicle argument alone does not enforce allowedModes in the path calculator.
        Network modeNetwork = NetworkUtils.createNetwork();
        new TransportModeNetworkFilter(network).filter(modeNetwork, Set.of(mode));
        DisallowedNextLinksUtils.clean(modeNetwork);
        Link reference = modeNetwork.getLinks().get(referenceLink.getId());
        Iterator<Id<Link>> iterator = linkIds.iterator();
        Set<Id<Link>> minimum = Collections.synchronizedSet(new HashSet<>(linkIds));
        minimum.add(reference.getId());
        minimum.addAll(referenceConnections);
        var failure = new AtomicReference<Throwable>();
        // Stock SpeedyALT stops at the destination junction without checking the final turn.
        // Keep the legal approach too, otherwise an outside connecting road can be lost.
        var factory = new MemoryEfficientSpeedyALTFactory();
        LOG.info("Minimum-network routing for {} uses optimized SpeedyALT with destination-turn checks: {} links, {} workers",
                mode, linkIds.size(), Math.min(numberOfThreads, linkIds.size()));
        var threads = new ArrayList<Thread>();
        var progress = new ParallelProgress("Finding minimum network ...", linkIds.size());
        progress.start();
        try {
            for (int i = 0; i < Math.min(numberOfThreads, linkIds.size()); i++) {
                var worker = new Worker(modeNetwork, reference, iterator, progress, minimum, factory, mode, failure);
                Thread thread = new Thread(worker, "minimum-network-" + mode + "-" + i);
                thread.setUncaughtExceptionHandler((t, error) -> failure.compareAndSet(null, error));
                threads.add(thread);
                thread.start();
            }
            for (Thread thread : threads) thread.join();
        } catch (InterruptedException interrupted) {
            threads.forEach(Thread::interrupt);
            // Finish workers before returning; no partial result may be built in the background.
            for (Thread thread : threads) {
                while (thread.isAlive()) {
                    try { thread.join(); } catch (InterruptedException again) { interrupted.addSuppressed(again); }
                }
            }
            throw interrupted;
        } finally {
            progress.close();
        }
        if (failure.get() != null) {
            throw new IllegalStateException("Minimum-network construction failed for mode " + mode
                    + " and reference link " + reference.getId() + ": " + failure.get().getMessage(), failure.get());
        }
        return minimum;
    }

    private class Worker implements Runnable {
        private final Network modeNetwork;
        private final Link reference;
        private final Iterator<Id<Link>> iterator;
        private final ParallelProgress progress;
        private final Set<Id<Link>> minimum;
        private final LeastCostPathCalculatorFactory factory;
        private final String mode;
        private final AtomicReference<Throwable> failure;
        private final Vehicle vehicle;

        Worker(Network modeNetwork, Link reference, Iterator<Id<Link>> iterator, ParallelProgress progress,
                Set<Id<Link>> minimum, LeastCostPathCalculatorFactory factory, String mode, AtomicReference<Throwable> failure) {
            this.modeNetwork = modeNetwork;
            this.reference = reference;
            this.iterator = iterator;
            this.progress = progress;
            this.minimum = minimum;
            this.factory = factory;
            this.mode = mode;
            this.failure = failure;
            var type = VehicleUtils.createVehicleType(Id.createVehicleTypeId("cutterType:" + mode));
            type.setNetworkMode(mode);
            vehicle = VehicleUtils.createVehicle(Id.createVehicleId("cutterVehicle:" + mode + ":"
                    + ThreadLocalRandom.current().nextLong(Long.MAX_VALUE)), type);
        }

        @Override public void run() {
            var time = new FreeSpeedTravelTime();
            LeastCostPathCalculator calculator;
            // Share graph preprocessing, but keep calculator state private to each worker.
            synchronized (factory) {
                calculator = factory.createPathCalculator(modeNetwork, new OnlyTimeDependentTravelDisutility(time), time);
            }
            Set<Id<Link>> forward = new HashSet<>(), backward = new HashSet<>();
            List<Id<Link>> tasks = new ArrayList<>(batchSize);
            while (failure.get() == null && !Thread.currentThread().isInterrupted()) {
                tasks.clear();
                synchronized (iterator) {
                    while (iterator.hasNext() && tasks.size() < batchSize) tasks.add(iterator.next());
                }
                if (tasks.isEmpty()) return;
                for (Id<Link> id : tasks) {
                    if (failure.get() != null || Thread.currentThread().isInterrupted()) return;
                    Link link = modeNetwork.getLinks().get(id);
                    BorderEndpointRole role = BorderEndpointRole.of(link);
                    if (role != BorderEndpointRole.EXIT && !forward.contains(id)) {
                        retainPath(calculator, link, reference, forward, link, "connector/link -> reference");
                    }
                    if (role != BorderEndpointRole.ENTRANCE && !backward.contains(id)) {
                        retainPath(calculator, reference, link, backward, link, "reference -> connector/link");
                    }
                }
                minimum.addAll(forward);
                minimum.addAll(backward);
                progress.update(tasks.size());
            }
        }

        private void retainPath(LeastCostPathCalculator calculator, Link from, Link to, Set<Id<Link>> retained,
                Link required, String direction) {
            var path = calculator.calcLeastCostPath(from, to, 0, null, vehicle);
            if (path == null) {
                throw new IllegalStateException("Unreachable " + BorderEndpointRole.of(required) + " link "
                        + required.getId() + " for mode " + mode + "; required direction " + direction
                        + " (" + from.getId() + " -> " + to.getId() + ")");
            }
            path.links.forEach(link -> retained.add(link.getId()));
            retained.add(required.getId());
        }
    }

    /** Choose a reference inside the legal-turn core, where connecting paths cannot strand turn history. */
    public void referenceLinkShouldContainMode(String mode) {
        if (mode.equals(referenceMode)) return;
        var connectivity = TerminalNetworkConnectivity.inspect(network, mode);
        // Rare networks can carry pending multi-link restrictions on every possible reference.
        // Retain their whole legal core so connecting paths can resolve that history inside it.
        referenceConnections = connectivity.referenceLinks().isEmpty() ? connectivity.coreLinks() : Set.of();
        var references = referenceConnections.isEmpty() ? connectivity.referenceLinks() : referenceConnections;
        referenceLink = network.getLinks().values().stream()
                .filter(link -> references.contains(link.getId()))
                .min(java.util.Comparator.comparingDouble(link -> CoordUtils.calcEuclideanDistance(interiorPoint, link.getCoord())))
                .orElseThrow(() -> new IllegalStateException("No ordinary reference link in the turn-aware connected core for mode " + mode));
        referenceMode = mode;
    }
}
