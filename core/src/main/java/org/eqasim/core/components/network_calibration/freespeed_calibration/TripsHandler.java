package org.eqasim.core.components.network_calibration.freespeed_calibration;

import com.google.inject.Provider;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.eqasim.core.components.network_calibration.LinkCategorizer;
import org.eqasim.core.components.network_calibration.NetworkCalibrationConfigGroup;
import org.eqasim.core.components.routing.speedy.MemoryEfficientSpeedyALTFactory;
import org.eqasim.core.scenario.cutter.network.RoadNetwork;
import org.matsim.api.core.v01.Coord;
import org.matsim.api.core.v01.network.Link;
import org.matsim.api.core.v01.network.Network;
import org.matsim.api.core.v01.network.Node;
import org.matsim.core.network.NetworkUtils;
import org.matsim.core.router.costcalculators.OnlyTimeDependentTravelDisutility;
import org.matsim.core.router.util.LeastCostPathCalculator;
import org.matsim.core.router.util.LeastCostPathCalculatorFactory;
import org.matsim.core.router.util.TravelTime;
import org.matsim.core.trafficmonitoring.FreeSpeedTravelTime;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

public class TripsHandler {
    private static final Logger logger = LogManager.getLogger(TripsHandler.class);

    private final Network sourceNetwork;
    private final Network network;
    private final LinkCategorizer categorizer;
    private final List<ObservedTripsTravelTimesCsvHandler.ObservedSpeedTrip> observedTrips;
    private final int threads;
    private final TravelTime carTravelTime;
    private final boolean isActivated;
    private final boolean isCalibrating;
    private final Provider<LeastCostPathCalculatorFactory> routerFactoryProvider;
    private final FreeSpeedCalibrationConfigGroup freespeedConfig;

    public TripsHandler(Network network,
                        NetworkCalibrationConfigGroup config,
                        FreeSpeedCalibrationConfigGroup freespeedConfig,
                        LinkCategorizer categorizer,
                        TravelTime carTravelTime,
                        Provider<LeastCostPathCalculatorFactory> routerFactoryProvider,
                        int threads) {
        this.sourceNetwork = network;
        this.network = new RoadNetwork(network);
        this.freespeedConfig = freespeedConfig;
        this.routerFactoryProvider = routerFactoryProvider;
        this.categorizer = categorizer;
        this.carTravelTime = carTravelTime;
        this.threads = threads;
        this.isActivated = config.isFreeSpeedFactorActivated() && config.isActivated();
        this.isCalibrating = this.isActivated && config.isFreeSpeedFactorCalibrationActivated();

        if (isActivated && isCalibrating) {
                if (carTravelTime == null) {
                    throw new IllegalStateException("car TravelTime is required for freespeed calibration and must include simulated conditions.");
                }

                if (carTravelTime instanceof FreeSpeedTravelTime) {
                    throw new IllegalStateException("Freespeed calibration requires congested simulated car TravelTime, but FreeSpeedTravelTime was provided.");
                }

                if (!freespeedConfig.hasObservedTripsFile()) {
                    throw new IllegalArgumentException("observedTripsFile must be provided for freespeed calibration.");
                }

                this.observedTrips = ObservedTripsTravelTimesCsvHandler.readTrips(freespeedConfig.getObservedTripsFile());
                logger.info("Freespeed calibration initialized with {} observed trips", observedTrips.size());
        } else {
                this.observedTrips = List.of();
        }

    }

    public Map<FreespeedCalibrationKey, FreespeedFactorManager.GroupStats> routeTrips(){
        long start = System.nanoTime();
        try {
            return routeTripsAndCollectGroupStats();
        } finally {
            logger.info("Freespeed observed-trip routing total: trips={}, seconds={}",
                    observedTrips.size(), (System.nanoTime() - start) / 1e9);
        }
    }

    private Map<FreespeedCalibrationKey, FreespeedFactorManager.GroupStats> routeTripsAndCollectGroupStats() {
        logger.info("Start routing trips and collecting group stats for freespeed calibration");
        if (observedTrips.isEmpty()) return Map.of();
        // Filtering copies links. Keep fallback times and ALT minimum costs in
        // sync with factors applied to the simulation network in earlier passes.
        // This happens before workers start; topology/restrictions remain fixed.
        long refreshStart = System.nanoTime();
        for (Link link : network.getLinks().values()) {
            link.setFreespeed(sourceNetwork.getLinks().get(link.getId()).getFreespeed());
        }
        logger.info("Calibration copied-speed refresh took {} seconds", (System.nanoTime() - refreshStart) / 1e9);
        logger.info("Using car TravelTime implementation for calibration routing: {}", carTravelTime.getClass().getName());
        int workerCount = Math.max(1, Math.min(threads, observedTrips.size()));
        long preparationStart = System.nanoTime();
        // Resolve the injected factory once: RunSimulation's optimized-router override
        // is inherited here. Shared graph/times, private search state per worker.
        LeastCostPathCalculatorFactory configured = routerFactoryProvider.get();
        // Factors (and hence ALT lower bounds) change after each calibration pass.
        // Do not accumulate obsolete landmark sets in the simulation singleton.
        LeastCostPathCalculatorFactory factory = configured instanceof MemoryEfficientSpeedyALTFactory
                ? new MemoryEfficientSpeedyALTFactory() : configured;
        logger.info("Calibration router: {}; workers={}", factory.getClass().getName(), workerCount);
        var costs = new OnlyTimeDependentTravelDisutility(carTravelTime);
        var routers = new ArrayList<LeastCostPathCalculator>(workerCount);
        // make sure the quadtree is built before parallel routing starts
        if (!network.getNodes().isEmpty()) NetworkUtils.getNearestNode(network,
                network.getNodes().values().iterator().next().getCoord());
        for (int i = 0; i < workerCount; i++) routers.add(factory.createPathCalculator(network, costs, carTravelTime));
        logger.info("Calibration routing preparation took {} seconds", (System.nanoTime() - preparationStart) / 1e9);
        long routingStart = System.nanoTime();
        // Claim one input trip at a time; faster workers automatically process more trips.
        var nextTrip = new java.util.concurrent.atomic.AtomicInteger();
        List<Future<RoutingChunkResult>> futures = new ArrayList<>();

        Map<FreespeedCalibrationKey, FreespeedFactorManager.GroupStats> groupStats = new HashMap<>();
        int routedTrips = 0;
        int acceptedTrips = 0;

        try (ExecutorService executor = Executors.newFixedThreadPool(workerCount)) {
            for (int i = 0; i < workerCount; i++) {
                var router = routers.get(i);
                int worker = i;
                futures.add(executor.submit(() -> routeTripsChunk(router, nextTrip, worker)));
            }
            for (Future<RoutingChunkResult> future : futures) {
                RoutingChunkResult chunkResult = future.get();
                mergeGroupStats(groupStats, chunkResult.groupStats);
                routedTrips += chunkResult.routedTrips;
                acceptedTrips += chunkResult.acceptedTrips;
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new RuntimeException("Interrupted while routing observed trips for freespeed calibration", e);
        } catch (ExecutionException e) {
            throw new RuntimeException("Failed to route observed trips for freespeed calibration", e);
        }

        logger.info("\t Routed {} observed trips for freespeed calibration", routedTrips);
        logger.info("\t Accepted {} observed trips for freespeed calibration after applying distance-based filter", acceptedTrips);
        logger.info("Calibration routing and statistics merge took {} seconds", (System.nanoTime() - routingStart) / 1e9);
        return groupStats;
    }

    private RoutingChunkResult routeTripsChunk(LeastCostPathCalculator router,
            java.util.concurrent.atomic.AtomicInteger nextTrip, int worker) {
        long start = System.nanoTime();
        int assignedTrips = 0;
        double assignedDistance = 0;
        Map<FreespeedCalibrationKey, FreespeedFactorManager.GroupStats> localStats = new HashMap<>();
        int routedTrips = 0;
        int acceptedTrips = 0;

        for (int i; !Thread.currentThread().isInterrupted() && (i = nextTrip.getAndIncrement()) < observedTrips.size();) {
            var trip = observedTrips.get(i);
            assignedTrips++;
            assignedDistance += trip.traveledDistanceMeters;
            if (trip.travelTimeSeconds <= 0.0) {
                continue;
            }

            Coord fromCoord = new Coord(trip.departureX, trip.departureY);
            Coord toCoord = new Coord(trip.arrivalX, trip.arrivalY);

            Node fromNode = NetworkUtils.getNearestNode(network, fromCoord);
            Node toNode = NetworkUtils.getNearestNode(network, toCoord);

            if (fromNode == null || toNode == null) {
                continue;
            }

            LeastCostPathCalculator.Path path = router.calcLeastCostPath(fromNode, toNode, trip.departureTime, null, null);
            if (path == null || path.links == null || path.links.isEmpty() || path.travelTime <= 0.0) {
                continue;
            }

            routedTrips++;
            double simulatedDistance = path.links.stream().mapToDouble(Link::getLength).sum();
            double observedDistance = Math.max(0.0, trip.traveledDistanceMeters);
            double simulatedTravelTime = path.travelTime;
            double observedTravelTime = trip.travelTimeSeconds;
            if (!acceptRoutedTrip(observedDistance, observedTravelTime, simulatedDistance, simulatedTravelTime)) {
                continue;
            }

            double now = trip.departureTime;
            var seenGroups = new java.util.HashSet<FreespeedCalibrationKey>();
            for (Link link : path.links) {
                double linkTravelTime = computeLinkTravelTime(link, now);
                now += linkTravelTime;

                FreespeedCalibrationKey key = categorizer.getFreespeedCalibrationKey(link);
                if (key == null) {
                    continue;
                }

                double weight = simulatedTravelTime > 0.0 ? linkTravelTime / simulatedTravelTime : 0.0;
                if (!Double.isFinite(weight) || weight <= 0.0) {
                    weight = 1.0 / path.links.size();
                }

                FreespeedFactorManager.GroupStats stats = localStats.computeIfAbsent(key,
                        ignored -> new FreespeedFactorManager.GroupStats(freespeedConfig));

                stats.addStat(observedTravelTime, simulatedTravelTime, weight, link.getLength(), link.getFreespeed());
                if(!seenGroups.add(key)) stats.tripCount--; // Count observed trips, not links along a trip.
            }

            acceptedTrips++;
        }

        logger.info("Calibration worker {}: trips={}, targetDistanceKm={}, routed={}, accepted={}, seconds={}",
                worker, assignedTrips, assignedDistance / 1000,
                routedTrips, acceptedTrips, (System.nanoTime() - start) / 1e9);
        return new RoutingChunkResult(localStats, routedTrips, acceptedTrips);
    }

    private void mergeGroupStats(Map<FreespeedCalibrationKey, FreespeedFactorManager.GroupStats> destination,
                                 Map<FreespeedCalibrationKey, FreespeedFactorManager.GroupStats> source) {
        for (Map.Entry<FreespeedCalibrationKey, FreespeedFactorManager.GroupStats> entry : source.entrySet()) {
            FreespeedFactorManager.GroupStats destinationStats = destination.computeIfAbsent(entry.getKey(),
                    ignored -> new FreespeedFactorManager.GroupStats(freespeedConfig));
            FreespeedFactorManager.GroupStats sourceStats = entry.getValue();
            destinationStats.merge(sourceStats);
        }
    }


    private boolean acceptRoutedTrip(double observedDistance, double observedTravelTime, double simulatedDistance, double simulatedTravelTime){
        if (observedDistance <= freespeedConfig.getMinTripDistance()
                || observedTravelTime <= freespeedConfig.getMinTripTravelTime()
                || simulatedDistance <= freespeedConfig.getMinTripDistance()
                || simulatedTravelTime <= freespeedConfig.getMinTripTravelTime()) {
            return false;
        }
        if (Math.abs((simulatedDistance - observedDistance) / observedDistance) > freespeedConfig.getMaxDistanceError()) {
            return false;
        }
        double relativeTravelTimeError = (simulatedTravelTime - observedTravelTime) / observedTravelTime;
        return relativeTravelTimeError >= freespeedConfig.getMinTravelTimeError()
                && relativeTravelTimeError <= freespeedConfig.getMaxTravelTimeError();
    }

    private double computeLinkTravelTime(Link link, double time) {
        return carTravelTime.getLinkTravelTime(link, time, null, null);
    }

    private record RoutingChunkResult(Map<FreespeedCalibrationKey, FreespeedFactorManager.GroupStats> groupStats, int routedTrips, int acceptedTrips) {}
}
