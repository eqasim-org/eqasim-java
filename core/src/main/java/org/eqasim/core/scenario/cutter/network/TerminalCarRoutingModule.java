package org.eqasim.core.scenario.cutter.network;

import java.util.HashSet;
import java.util.Map;

import org.matsim.api.core.v01.Scenario;
import org.matsim.api.core.v01.TransportMode;
import org.matsim.api.core.v01.network.Network;
import org.matsim.core.controler.AbstractModule;
import org.matsim.core.router.DefaultRoutingModules;
import org.matsim.core.router.MultimodalLinkChooser;
import org.matsim.core.router.RoutingModule;
import org.matsim.core.router.SingleModeNetworksCache;
import org.matsim.core.router.costcalculators.TravelDisutilityFactory;
import org.matsim.core.router.util.LeastCostPathCalculatorFactory;
import org.matsim.core.router.util.TravelTime;
import org.matsim.core.utils.timing.TimeInterpretation;
import org.matsim.core.config.groups.RoutingConfigGroup.AccessEgressType;

import com.google.inject.Provides;
import com.google.inject.Singleton;
import com.google.inject.name.Named;

/** Use normal MATSim routing with terminal-aware connectivity validation, without changing the config. */
public final class TerminalCarRoutingModule extends AbstractModule {
    private static final String NETWORK = "eqasim:cutter:terminalCarNetwork";
    private final boolean requireOrdinaryConnectivity;

    public TerminalCarRoutingModule() { this(true); }

    private TerminalCarRoutingModule(boolean requireOrdinaryConnectivity) {
        this.requireOrdinaryConnectivity = requireOrdinaryConnectivity;
    }

    /** Input may contain unused disconnected branches; the cutter must validate its required anchors and output. */
    public static TerminalCarRoutingModule forInputNetwork() { return new TerminalCarRoutingModule(false); }

    public static boolean isRequired(Network network) {
        return network.getLinks().values().stream().anyMatch(link -> link.getAllowedModes().contains(TransportMode.car)
                && BorderEndpointRole.of(link) != BorderEndpointRole.ORDINARY);
    }

    @Override public void install() { }

    @Provides @Singleton @Named(NETWORK)
    Network validatedNetwork(SingleModeNetworksCache networks) {
        Network network = networks.getOrCreateSingleModeNetwork(TransportMode.car);
        var valid = TerminalNetworkConnectivity.retainedLinks(network, TransportMode.car);
        if (!requireOrdinaryConnectivity) return network;
        var invalid = new HashSet<>(network.getLinks().keySet());
        invalid.removeAll(valid);
        if (!invalid.isEmpty()) {
            throw new IllegalStateException("Car routing network contains ordinary links outside the connected core"
                    + " and valid terminal corridors: " + invalid.stream().limit(10).toList());
        }
        return network;
    }

    @Provides @Named(TransportMode.car)
    RoutingModule carRouter(Scenario scenario, @Named(NETWORK) Network network,
            Map<String, TravelTime> times,
            Map<String, TravelDisutilityFactory> costs, LeastCostPathCalculatorFactory factory,
            @Named(TransportMode.walk) RoutingModule walk, TimeInterpretation timing, MultimodalLinkChooser chooser) {
        TravelTime time = java.util.Objects.requireNonNull(times.get(TransportMode.car), "No car travel-time binding");
        var calculator = factory.createPathCalculator(network,
                costs.get(TransportMode.car).createTravelDisutility(time), time);
        if (scenario.getConfig().routing().getAccessEgressType() == AccessEgressType.none) {
            return DefaultRoutingModules.createPureNetworkRouter(TransportMode.car,
                    scenario.getPopulation().getFactory(), scenario, network, calculator);
        }
        return DefaultRoutingModules.createAccessEgressNetworkRouter(TransportMode.car, calculator,
                scenario, network, walk, timing, chooser);
    }
}
