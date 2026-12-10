package org.eqasim.switzerland.ch_cmdp.runtime;

import java.io.IOException;

import ch.sbb.matsim.config.SwissRailRaptorConfigGroup;
import ch.sbb.matsim.mobsim.qsim.SBBTransitModule;
import ch.sbb.matsim.mobsim.qsim.pt.SBBTransitEngineQSimModule;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.eqasim.core.components.routing.speedy.MemoryEfficientRoutingModule;
import org.eqasim.core.components.scoring.AnalysisOnlyScoringModule;
import org.eqasim.core.components.travel_time.FloatTravelTimeModule;
import org.eqasim.switzerland.ch_cmdp.PTLinkVolumesModule;
import org.eqasim.switzerland.ch_cmdp.PTPassengerCountsModule;
import org.eqasim.switzerland.ch_cmdp.RunSimulation;
import org.eqasim.switzerland.ch_cmdp.StrategyWeightDecay.StrategyWeightDecayModule;
import org.eqasim.switzerland.ch_cmdp.SwitzerlandConfigurator;
import org.eqasim.switzerland.ch_cmdp.dsim.DsimIntegration;
import org.eqasim.switzerland.ch_cmdp.dsim.DsimJvmSupport;
import org.eqasim.switzerland.ch_cmdp.memory.ScenarioAttributeCleaner;
import org.eqasim.switzerland.ch_cmdp.routing.MissingTripRoutingModule;
import org.eqasim.switzerland.ch_cmdp.routing.pt_cache.PtRouteCacheModule;
import org.eqasim.switzerland.ch_cmdp.rustRouting.RustRoutingConfigGroup;
import org.eqasim.switzerland.ch_cmdp.rustRouting.RustRoutingModule;
import org.eqasim.switzerland.ch_cmdp.rustRouting.RustRoutingRuntime;
import org.eqasim.switzerland.ch_cmdp.tolls.TollsModule;
import org.eqasim.switzerland.ch_cmdp.transit_dwell.SampledTransitDwellConfigGroup;
import org.eqasim.switzerland.ch_cmdp.transit_dwell.SampledTransitDwellQSimModule;
import org.eqasim.switzerland.ch_cmdp.trucks.TruckRoutingModule;
import org.eqasim.switzerland.ch_cmdp.utils.link_stats.DetailedLinkStatisticsModule;
import org.eqasim.switzerland.ch_cmdp.walk.WalkConfigGroup;
import org.eqasim.switzerland.ch_cmdp.walk.WalkModule;
import org.matsim.api.core.v01.Scenario;
import org.matsim.core.config.CommandLine;
import org.matsim.core.config.CommandLine.ConfigurationException;
import org.matsim.core.config.Config;
import org.matsim.core.config.ConfigUtils;
import org.matsim.core.controler.Controler;
import org.matsim.core.scenario.ScenarioUtils;

/** Coordinates simulation setup and owns resources that must outlive controller construction and execution. */
public final class SimulationRunner {
    private static final Logger LOG = LogManager.getLogger(SimulationRunner.class);

    private SimulationRunner() { }

    public static void run(String[] args) throws ConfigurationException, IOException {
        CommandLine command = parseCommandLine(args);
        Options options = Options.read(command);
        var configurator = new SwitzerlandConfigurator(command);
        Config config = loadConfig(command, configurator);
        var rustSettings = RustRoutingModule.applyCommand(command, config);
        DsimIntegration dsim = DsimIntegration.fromCommand(command, config);
        boolean teleportBike = selectBikeTeleportation(command, config);
        if (relaunchDsimIfNeeded(dsim, args)) return;
        applyTrafficOptions(command, config);

        var runtime = new SimulationRuntime(config, dsim, teleportBike);
        Scenario scenario = loadScenario(config, configurator);
        runtime.preprocess(scenario, options.lightenScenario());
        runController(scenario, configurator, dsim, runtime, rustSettings, options);
    }

    /** Keep the command-line contract in one place, including options consumed by configurator extensions. */
    private static CommandLine parseCommandLine(String[] args) throws ConfigurationException {
        return new CommandLine.Builder(args)
                .requireOptions("config-path")
                .allowOptions(ScenarioAttributeCleaner.OPTION, MemoryEfficientRoutingModule.OPTION,
                        FloatTravelTimeModule.OPTION, DsimIntegration.OPTION, DsimIntegration.SIMULATE_BIKES_OPTION,
                        PtRouteCacheModule.OPTION, SimulationRuntime.TELEPORT_BIKE_OPTION, AnalysisOnlyScoringModule.OPTION,
                        RustRoutingModule.OPTION)
                .allowPrefixes("mode-parameter", "cost-parameter", "preventwaitingtoentertraffic", "samplingRateForPT")
                .build();
    }

    /** Apply defaults before command-line overrides, then configure optional PT caching. */
    private static Config loadConfig(CommandLine command, SwitzerlandConfigurator configurator)
            throws ConfigurationException {
        Config config = ConfigUtils.loadConfig(command.getOptionStrict("config-path"),
                new SampledTransitDwellConfigGroup(), new SimulationRuntimeConfigGroup(),
                new RustRoutingConfigGroup(), new WalkConfigGroup());
        configurator.updateConfig(config);
        configurator.configure(config);
        command.applyConfiguration(config);
        PtRouteCacheModule.applyCommand(command, config);
        return config;
    }

    /** Resolve bike behavior before launching the engine or modifying scenario data. */
    private static boolean selectBikeTeleportation(CommandLine command, Config config) throws ConfigurationException {
        boolean teleportBike = command.hasOption(SimulationRuntime.TELEPORT_BIKE_OPTION)
                ? SimulationRuntime.teleportBike(command)
                : ConfigUtils.addOrGetModule(config, SimulationRuntimeConfigGroup.class).isTeleportBike();
        if (teleportBike && DsimIntegration.simulateBikes(command))
            throw new ConfigurationException("teleport-bike conflicts with --dsim-simulate-bikes true");
        return teleportBike;
    }

    /** Relaunch the same entry point when DSim needs JVM module access; preserve the child process exit code. */
    private static boolean relaunchDsimIfNeeded(DsimIntegration dsim, String[] args) throws IOException {
        if (dsim == null) return false;
        var exit = DsimJvmSupport.runWithModuleAccess(RunSimulation.class.getName(), args);
        if (exit.isEmpty()) return false;
        System.exit(exit.getAsInt());
        return true;
    }

    private static void applyTrafficOptions(CommandLine command, Config config) {
        if (command.getOption("preventwaitingtoentertraffic").filter("y"::equals).isPresent())
            config.qsim().setPcuThresholdForFlowCapacityEasing(1.0);
    }

    /** Load and adjust the original scenario before runtime cleanup or engine-specific network changes. */
    private static Scenario loadScenario(Config config, SwitzerlandConfigurator configurator) {
        Scenario scenario = ScenarioUtils.createScenario(config);
        var raptor = ConfigUtils.addOrGetModule(config, SwissRailRaptorConfigGroup.class);
        LOG.info("Configured PT transfer penalties: {}", raptor.getModeToModeTransferPenaltyParameterSets());
        configurator.configureScenario(scenario);
        ScenarioUtils.loadScenario(scenario);
        configurator.adjustScenario(scenario);
        configurator.adjustPTpcu(scenario);
        return scenario;
    }

    /** Start native preprocessing on the prepared network and close it even if controller setup or execution fails. */
    private static void runController(Scenario scenario, SwitzerlandConfigurator configurator, DsimIntegration dsim,
            SimulationRuntime runtime, RustRoutingConfigGroup rustSettings, Options options) {
        try (var rust = RustRoutingModule.prepare(scenario, rustSettings)) {
            var controller = createController(scenario, configurator, dsim, runtime, rust, options);
            // Record runtime settings; SimulationRuntime restores the final exported configuration separately.
            ConfigUtils.writeConfig(scenario.getConfig(), "run_config.xml");
            controller.run();
        }
    }

    private static Controler createController(Scenario scenario, SwitzerlandConfigurator configurator,
            DsimIntegration dsim, SimulationRuntime runtime, RustRoutingRuntime rust, Options options) {
        var controller = new Controler(scenario);
        if (options.floatTravelTimes()) controller.addOverridingModule(new FloatTravelTimeModule());
        if (dsim == null) configurator.configureController(controller);
        else dsim.configureController(controller, configurator);
        // DSim retains its scoring setup; the QSim optimization checks whether conventional scoring is needed.
        if (dsim == null && options.analysisOnlyScoring())
            controller.addOverridingModule(new AnalysisOnlyScoringModule());
        runtime.install(controller);
        configureRouting(controller, rust, options);
        configureSimulationModules(controller, dsim);
        configureTransitEngine(controller, dsim);
        return controller;
    }

    /** Install routing backends before the cache, so cached PT requests wrap the selected backend. */
    private static void configureRouting(Controler controller, RustRoutingRuntime rust, Options options) {
        controller.addOverridingModule(new WalkModule());
        controller.addOverridingModule(new MissingTripRoutingModule());
        if (options.efficientRouting()) controller.addOverridingModule(new MemoryEfficientRoutingModule());
        if (rust != null) controller.addOverridingModule(new RustRoutingModule(rust));
        controller.addOverridingModule(new PtRouteCacheModule());
    }

    private static void configureSimulationModules(Controler controller, DsimIntegration dsim) {
        // Passenger counts handle both engines; link volumes still require physical PT vehicle events.
        controller.addOverridingModule(new PTPassengerCountsModule());
        if (dsim == null) controller.addOverridingModule(new PTLinkVolumesModule());
        controller.addOverridingModule(new StrategyWeightDecayModule());
        controller.addOverridingModule(new TollsModule());
        controller.addOverridingModule(new TruckRoutingModule());
        controller.addOverridingModule(new DetailedLinkStatisticsModule());
    }

    /** DSim installs its own timetable engine; SBB transit and sampled dwell apply only to QSim. */
    @SuppressWarnings("deprecation")
    private static void configureTransitEngine(Controler controller, DsimIntegration dsim) {
        if (dsim != null) return;
        controller.addOverridingModule(new SBBTransitModule());
        controller.configureQSimComponents(components -> new SBBTransitEngineQSimModule().configure(components));
        controller.addOverridingQSimModule(new SampledTransitDwellQSimModule());
    }

    private record Options(boolean lightenScenario, boolean efficientRouting, boolean floatTravelTimes,
            boolean analysisOnlyScoring) {
        static Options read(CommandLine command) throws ConfigurationException {
            return new Options(ScenarioAttributeCleaner.isEnabled(command),
                    MemoryEfficientRoutingModule.isEnabled(command), FloatTravelTimeModule.isEnabled(command),
                    AnalysisOnlyScoringModule.isEnabled(command));
        }
    }
}
