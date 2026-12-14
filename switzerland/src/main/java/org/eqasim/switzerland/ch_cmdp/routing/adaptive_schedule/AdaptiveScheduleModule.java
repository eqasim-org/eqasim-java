package org.eqasim.switzerland.ch_cmdp.routing.adaptive_schedule;

import com.google.inject.*;
import com.google.inject.name.Named;
import ch.sbb.matsim.routing.pt.raptor.*;
import org.matsim.api.core.v01.*;
import org.matsim.core.config.*;
import org.matsim.core.controler.AbstractModule;
import org.matsim.core.router.*;
import org.matsim.pt.router.TransitRouter;

/** Opt-in routing overlay. Neither the mobsim schedule nor its normal output writer is rebound. */
public final class AdaptiveScheduleModule extends AbstractModule {
    @Override public void install() {
        var settings = ConfigUtils.addOrGetModule(getConfig(), AdaptiveScheduleConfigGroup.class);
        settings.validate();
        if (!settings.isEnabled() || !getConfig().transit().isUseTransit() || !"qsim".equals(getConfig().controller().getMobsim())) return;
        bind(AdaptiveScheduleListener.class).in(Singleton.class);
        bind(Raptors.class).in(Singleton.class);
        addEventHandlerBinding().to(AdaptiveScheduleListener.class);
        addControllerListenerBinding().to(AdaptiveScheduleListener.class);
        bind(SwissRailRaptor.class).toProvider(Raptors.class);
        bind(TransitRouter.class).toProvider(TransitProvider.class);
        for (String mode : getConfig().transit().getTransitModes()) addRoutingModuleBinding(mode).toProvider(RoutingProvider.class);
    }
    @Provides @Singleton AdaptiveScheduleState state(Scenario scenario) { return AdaptiveScheduleState.get(scenario); }

    /** Replace the shared Raptor data once per version; worker routers retain their own search state. */
    @Singleton public static final class Raptors implements Provider<SwissRailRaptor> {
        @Inject AdaptiveScheduleState state;
        @Inject Config config;
        @Inject RaptorParametersForPerson parameters;
        @Inject RaptorRouteSelector selector;
        @Inject Provider<RaptorStopFinder> stops;
        @Inject OccupancyData occupancy;
        @Inject RaptorInVehicleCostCalculator vehicleCosts;
        @Inject RaptorTransferCostCalculator transferCosts;
        private long version = -1;
        private SwissRailRaptorFactory factory;
        @Override public synchronized SwissRailRaptor get() {
            var snapshot = state.snapshot();
            if (snapshot.version() != version) {
                factory = new SwissRailRaptorFactory(state.routingScenario(snapshot), config, parameters, selector,
                        stops, occupancy, vehicleCosts, transferCosts, null);
                version = snapshot.version();
                long start = System.nanoTime(); var router = factory.get();
                org.apache.logging.log4j.LogManager.getLogger(getClass()).info("Adaptive Raptor timetable version {} prepared in {} s",
                        version, (System.nanoTime() - start) / 1e9);
                return router;
            }
            return factory.get();
        }
    }
    public static final class RoutingProvider implements Provider<RoutingModule> {
        @Inject AdaptiveScheduleState state;
        @Inject Raptors raptors;
        @Inject @Named(TransportMode.walk) RoutingModule walk;
        @Override public RoutingModule get() {
            return new RoutingModule() {
                private long version = -1; private RoutingModule delegate;
                @Override public java.util.List<? extends org.matsim.api.core.v01.population.PlanElement> calcRoute(RoutingRequest request) {
                    var snapshot = state.snapshot();
                    if (version != snapshot.version()) {
                        delegate = new SwissRailRaptorRoutingModule(raptors.get(), snapshot.schedule(), state.scenario.getNetwork(), walk);
                        version = snapshot.version();
                    }
                    return delegate.calcRoute(request);
                }
            };
        }
    }
    public static final class TransitProvider implements Provider<TransitRouter> {
        @Inject AdaptiveScheduleState state;
        @Inject Raptors raptors;
        @Override public TransitRouter get() {
            return new TransitRouter() {
                private long version = -1; private SwissRailRaptor delegate;
                @Override public java.util.List<? extends org.matsim.api.core.v01.population.PlanElement> calcRoute(RoutingRequest request) {
                    if (version != state.snapshot().version()) { delegate = raptors.get(); version = state.snapshot().version(); }
                    return delegate.calcRoute(request);
                }
            };
        }
    }
}
