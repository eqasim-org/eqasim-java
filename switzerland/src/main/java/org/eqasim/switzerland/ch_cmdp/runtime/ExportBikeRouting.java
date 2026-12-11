package org.eqasim.switzerland.ch_cmdp.runtime;

import com.google.inject.Injector;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Supplier;
import java.util.function.Function;
import org.apache.logging.log4j.LogManager;
import org.eqasim.core.components.routing.speedy.MemoryEfficientSpeedyALTFactory;
import org.eqasim.core.components.traffic.CrossingPenalty;
import org.eqasim.core.components.traffic.bike.*;
import org.eqasim.switzerland.ch_cmdp.routing.MissingTripRouting;
import org.eqasim.switzerland.ch_cmdp.routing.precomputed.PrecomputedBikeRoutes;
import org.eqasim.switzerland.ch_cmdp.routing.precomputed.PrecomputedRoutes;
import org.eqasim.switzerland.ch_cmdp.routing.bike.BikeConfigGroup;
import org.matsim.api.core.v01.Scenario;
import org.matsim.api.core.v01.Id;
import org.matsim.api.core.v01.TransportMode;
import org.matsim.api.core.v01.network.Network;
import org.matsim.api.core.v01.population.Population;
import org.matsim.core.config.Config;
import org.matsim.core.config.groups.RoutingConfigGroup.AccessEgressType;
import org.matsim.core.network.NetworkUtils;
import org.matsim.core.router.*;
import org.matsim.core.router.util.LeastCostPathCalculatorFactory;
import org.matsim.core.scenario.checkers.ScenarioChecker;
import org.matsim.core.utils.timing.TimeInterpretation;
import org.matsim.facilities.ActivityFacilities;
import org.matsim.households.Households;
import org.matsim.lanes.Lanes;
import org.matsim.pt.transitSchedule.api.TransitSchedule;
import org.matsim.vehicles.Vehicles;
import org.matsim.vehicles.VehicleType;
import org.matsim.vehicles.VehicleUtils;

/** Routes missing bike trips on restored data, without changing the live controller's routing config or caches. */
final class ExportBikeRouting {
    private ExportBikeRouting() { }

    @SuppressWarnings("deprecation")
    static void run(Scenario source, Config target, Supplier<Injector> services) {
        Scenario view = new ExportScenario(source, target);
        var modes = Set.of(TransportMode.bike);
        if (!MissingTripRouting.hasMissingRoutes(view, modes)) return;
        long started = System.nanoTime();
        var logger = LogManager.getLogger(ExportBikeRouting.class);
        logger.info("Preparing missing bike network routes before final scenario export");
        var injector = services.get();
        // Final export uses the restored road network, so never reuse paths on DSim's temporary bike layer.
        var precomputed = BikeConfigGroup.usesFile(target)
                ? new PrecomputedBikeRoutes(injector.getInstance(PrecomputedRoutes.class)) : null;
        prepareBikeVehicles(source);
        // Build only the bike routing graph, after the temporary layer and archived attributes are restored.
        var network = new SingleModeNetworksCache(source.getNetwork(), target.network())
                .getOrCreateSingleModeNetwork(TransportMode.bike);
        if (network.getLinks().isEmpty()) throw new IllegalStateException("Cannot export network-bike trips: no bike links");
        // Initialize the shared spatial lookup before parallel workers use it.
        NetworkUtils.getNearestLink(network, network.getLinks().values().iterator().next().getCoord());
        var data = new BikeLinkData(network);
        var travelTime = new BikeTravelTime(new BikeGradientBasedLinkSpeedCalculator(
                injector.getInstance(CrossingPenalty.class), data));
        var costs = new BikeTravelDisutilityFactory(data);
        // A fresh factory avoids stale graphs from the DSim network or its separate bicycle layer.
        var factory = new MemoryEfficientSpeedyALTFactory();
        var time = TimeInterpretation.create(target);
        MissingTripRouting.run(view, target.global().getNumberOfThreads(), modes, () -> {
            Function<LeastCostPathCalculatorFactory, RoutingModule> build = pathFactory -> {
                var path = pathFactory.createPathCalculator(network, costs.createTravelDisutility(travelTime), travelTime);
                if (target.routing().getAccessEgressType() == AccessEgressType.none)
                    return DefaultRoutingModules.createPureNetworkRouter(TransportMode.bike,
                            source.getPopulation().getFactory(), view, network, path);
                var walk = target.routing().getAccessEgressType() == AccessEgressType.walkConstantTimeToLink
                        ? null : injector.getProvider(TripRouter.class).get().getRoutingModule(TransportMode.walk);
                return DefaultRoutingModules.createAccessEgressNetworkRouter(TransportMode.bike, path, view,
                        network, walk, time, injector.getInstance(MultimodalLinkChooser.class));
            };
            var bike = precomputed == null ? build.apply(factory) : precomputed.wrap(build, factory);
            var router = new TripRouter.Builder(target).setRoutingModule(TransportMode.bike, bike).build();
            return new MissingTripRouting.Worker(view, router, time);
        });
        logger.info("Prepared final bike routes in {} seconds", (System.nanoTime() - started) / 1e9);
    }

    /** Teleported modes are omitted by startup vehicle preparation; exported network legs need those IDs too. */
    @SuppressWarnings("deprecation")
    private static void prepareBikeVehicles(Scenario scenario) {
        var vehicles = scenario.getVehicles();
        for (var person : scenario.getPopulation().getPersons().values()) {
            boolean hasBike = person.getPlans().stream().anyMatch(plan -> TripStructureUtils.getLegs(plan).stream()
                    .anyMatch(leg -> TransportMode.bike.equals(leg.getMode())));
            if (!hasBike) continue;
            var id = VehicleUtils.hasVehicleId(person, TransportMode.bike)
                    ? VehicleUtils.getVehicleId(person, TransportMode.bike)
                    : VehicleUtils.createVehicleId(person, TransportMode.bike);
            if (!vehicles.getVehicles().containsKey(id)) {
                var types = VehicleUtils.getVehicleTypes(person);
                var defaultTypeId = Id.create(TransportMode.bike, VehicleType.class);
                var typeId = types == null ? defaultTypeId : types.getOrDefault(TransportMode.bike, defaultTypeId);
                var type = vehicles.getVehicleTypes().get(typeId);
                if (type == null) {
                    type = vehicles.getFactory().createVehicleType(typeId);
                    type.setNetworkMode(TransportMode.bike);
                    vehicles.addVehicleType(type);
                }
                vehicles.addVehicle(vehicles.getFactory().createVehicle(id, type));
            }
            if (!VehicleUtils.hasVehicleId(person, TransportMode.bike)) {
                // MATSim merges this entry with existing mode-to-vehicle assignments.
                VehicleUtils.insertVehicleIdsIntoAttributes(person, Map.of(TransportMode.bike, id));
            }
        }
    }

    /** Share all scenario data by reference while routing against the export configuration. */
    private record ExportScenario(Scenario source, Config target) implements Scenario {
        @Override public Config getConfig() { return target; }
        @Override public Network getNetwork() { return source.getNetwork(); }
        @Override public Population getPopulation() { return source.getPopulation(); }
        @Override public ActivityFacilities getActivityFacilities() { return source.getActivityFacilities(); }
        @Override public Vehicles getVehicles() { return source.getVehicles(); }
        @Override public Vehicles getTransitVehicles() { return source.getTransitVehicles(); }
        @Override public TransitSchedule getTransitSchedule() { return source.getTransitSchedule(); }
        @Override public Households getHouseholds() { return source.getHouseholds(); }
        @Override public Lanes getLanes() { return source.getLanes(); }
        @Override public Object getScenarioElement(String name) { return source.getScenarioElement(name); }
        @Override public void addScenarioElement(String name, Object value) { source.addScenarioElement(name, value); }
        @Override public void addScenarioChecker(ScenarioChecker checker) { source.addScenarioChecker(checker); }
        @Override public void removeScenarioChecker(ScenarioChecker checker) { source.removeScenarioChecker(checker); }
        @Override public List<ScenarioChecker> getScenarioCheckers() { return source.getScenarioCheckers(); }
        @Override public void checkConsistencyBeforeRun() { source.checkConsistencyBeforeRun(); }
        @Override public void checkConsistencyAfterRun() { source.checkConsistencyAfterRun(); }
    }
}
