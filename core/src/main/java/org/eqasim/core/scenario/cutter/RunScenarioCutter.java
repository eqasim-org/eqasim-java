package org.eqasim.core.scenario.cutter;

import java.io.File;
import java.io.IOException;
import java.util.Collection;
import java.util.HashSet;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ExecutionException;

import org.eqasim.core.misc.InjectorBuilder;
import org.eqasim.core.components.routing.speedy.MemoryEfficientRoutingModule;
import org.eqasim.core.scenario.cutter.extent.LinkRegionClassifier;
import org.eqasim.core.scenario.cutter.extent.ScenarioExtent;
import org.eqasim.core.scenario.cutter.extent.ShapeScenarioExtent;
import org.eqasim.core.scenario.cutter.facilities.CleanHomeFacilities;
import org.eqasim.core.scenario.cutter.facilities.FacilitiesCutter;
import org.eqasim.core.scenario.cutter.network.MinimumNetworkFinder;
import org.eqasim.core.scenario.cutter.network.CutterRouteValidator;
import org.eqasim.core.scenario.cutter.network.BorderEndpointDuplicator;
import org.eqasim.core.scenario.cutter.network.NetworkCutter;
import org.eqasim.core.scenario.cutter.network.RoadNetwork;
import org.eqasim.core.scenario.cutter.network.TerminalCarRoutingModule;
import org.eqasim.core.scenario.cutter.outside.OutsideActivityAdapter;
import org.eqasim.core.scenario.cutter.population.CleanHouseholds;
import org.eqasim.core.scenario.cutter.population.CleanVehicles;
import org.eqasim.core.scenario.cutter.population.PopulationCutter;
import org.eqasim.core.scenario.cutter.population.PopulationCutterModule;
import org.eqasim.core.scenario.cutter.population.MissingBikeRoutes;
import org.eqasim.core.scenario.cutter.population.RemoveEmptyPlans;
import org.eqasim.core.scenario.cutter.transit.DefaultStopSequenceCrossingPointFinder;
import org.eqasim.core.scenario.cutter.transit.StopSequenceCrossingPointFinder;
import org.eqasim.core.scenario.cutter.transit.TransitScheduleCutter;
import org.eqasim.core.scenario.cutter.transit.TransitVehiclesCutter;
import org.eqasim.core.scenario.routing.PopulationRouter;
import org.eqasim.core.scenario.routing.PopulationRouterModule;
import org.eqasim.core.scenario.validation.ScenarioValidator;
import org.eqasim.core.scenario.validation.VehiclesValidator;
import org.eqasim.core.simulation.EqasimConfigurator;
import org.eqasim.core.simulation.termination.EqasimTerminationConfigGroup;
import org.matsim.api.core.v01.Scenario;
import org.matsim.api.core.v01.network.Network;
import org.matsim.core.config.CommandLine;
import org.matsim.core.config.CommandLine.ConfigurationException;
import org.matsim.core.config.Config;
import org.matsim.core.config.ConfigUtils;
import org.matsim.core.scenario.ScenarioUtils;
import org.matsim.core.utils.timing.TimeInterpretationModule;

import com.google.inject.Injector;

public class RunScenarioCutter {

	public static final Collection<String> REQUIRED_ARGS = Set.of("config-path", "output-path", "extent-path");
	public static final Collection<String> OPTIONAL_ARGS = Set.of("threads", "prefix", "extent-attribute",
			"extent-value", "plans-path", "events-path", "skip-routing", EqasimConfigurator.CONFIGURATOR);

	static public void main(String[] args) throws ConfigurationException, IOException, InterruptedException, ExecutionException {
		CommandLine cmd = new CommandLine.Builder(args) //
				.requireOptions(REQUIRED_ARGS) //
				.allowOptions(OPTIONAL_ARGS) //
				.build();

		// Load some configuration
		String prefix = cmd.getOption("prefix").orElse("");
		int numberOfThreads = cmd.getOption("threads").map(Integer::parseInt)
				.orElse(Runtime.getRuntime().availableProcessors());

		File outputDirectory = new File(cmd.getOptionStrict("output-path")).getAbsoluteFile();
		ScenarioWriter.checkOutputDirectory(outputDirectory);

		// Load scenario extent
		File extentPath = new File(cmd.getOptionStrict("extent-path"));
		Optional<String> extentAttribute = cmd.getOption("extent-attribute");
		Optional<String> extentValue = cmd.getOption("extent-value");
		ScenarioExtent extent = new ShapeScenarioExtent.Builder(extentPath, extentAttribute, extentValue).build();

		// Load scenario
		EqasimConfigurator configurator = EqasimConfigurator.getInstance(cmd);
		Config config = ConfigUtils.loadConfig(cmd.getOptionStrict("config-path"));
		configurator.updateConfig(config);
		config.removeModule(EqasimTerminationConfigGroup.GROUP_NAME);
		cmd.applyConfiguration(config);

		VehiclesValidator.validate(config);

		Optional<String> plansPath = cmd.getOption("plans-path");

		if (plansPath.isPresent()) {
			File plansFile = new File(plansPath.get());

			if (!plansFile.exists()) {
				throw new IllegalStateException("Plans file does not exist: " + plansPath);
			} else {
				config.plans().setInputFile(plansFile.getAbsolutePath());
			}
		}

		Scenario scenario = ScenarioUtils.createScenario(config);
		configurator.configureScenario(scenario);
		ScenarioUtils.loadScenario(scenario);

		// Check validity before cutting
		ScenarioValidator scenarioValidator = new ScenarioValidator();
		boolean repairBikeRoutes = MissingBikeRoutes.hasMissingRoutes(scenario);
		if (!repairBikeRoutes) scenarioValidator.checkScenario(scenario);
		// Add slow reverse connectors before constructing routing copies or selecting connecting roads.
		int duplicatedBorderLinks = BorderEndpointDuplicator.run(scenario.getNetwork());
		org.apache.logging.log4j.LogManager.getLogger(RunScenarioCutter.class)
				.info("Added {} reverse border connectors (1 m/s, 1 vehicle/hour)", duplicatedBorderLinks);
		LinkRegionClassifier.classify(scenario.getNetwork(), extent);

		// Prepare road network
		Set<String> modes = new HashSet<>(config.routing().getNetworkModes());
		RoadNetwork roadNetwork = new RoadNetwork(scenario.getNetwork(), modes);

		// Optionally, load travel times and experienced boundary-crossing times in one event-file pass.
		CutterEventData eventData = CutterEventData.read(cmd.getOption("events-path"), roadNetwork,
				scenario.getNetwork(), config);

		// Cut population
		// TODO Check if we can remove stuff
		InjectorBuilder populationCutterBuilder = new InjectorBuilder(scenario, configurator) //
				.addOverridingModule(
						new PopulationCutterModule(extent, numberOfThreads, 64, eventData.getLinkTimingRegistry())) //
				.addOverridingModule(new CutterTravelTimeModule(eventData.getTravelTime())) //
				.addOverridingModule(new TimeInterpretationModule());
		// The optimized backend checks the final turn onto a destination link as well as intermediate turns.
		if (config.controller().getRoutingAlgorithmType() == org.matsim.core.config.groups.ControllerConfigGroup.RoutingAlgorithmType.SpeedyALT) {
			populationCutterBuilder.addOverridingModule(new MemoryEfficientRoutingModule());
		}
		if (scenario.getNetwork().getLinks().values().stream().anyMatch(BorderEndpointDuplicator::isConnector)) {
			// The uncut input may still have unused disconnected branches that the cutter will remove.
			populationCutterBuilder.addOverridingModule(TerminalCarRoutingModule.forInputNetwork());
		}
		Injector populationCutterInjector = populationCutterBuilder.build();

		// Repair only missing bike routes using the same routing services that the cutter already loads.
		if (repairBikeRoutes) {
			MissingBikeRoutes.run(scenario, numberOfThreads, populationCutterInjector.getProvider(MissingBikeRoutes.Worker.class));
			scenarioValidator.checkScenario(scenario);
		}

		PopulationCutter populationCutter = populationCutterInjector.getInstance(PopulationCutter.class);
		populationCutter.run(scenario.getPopulation());

		// ... and remove empty plans
		RemoveEmptyPlans removeEmptyPlans = new RemoveEmptyPlans();
		removeEmptyPlans.run(scenario.getPopulation());

		// ... and make outside activities consistent
		OutsideActivityAdapter outsideActivityAdapter = new OutsideActivityAdapter(roadNetwork);
		outsideActivityAdapter.run(scenario.getPopulation(), scenario.getActivityFacilities());

		// ... and make households consistent
		CleanHouseholds cleanHouseholds = new CleanHouseholds(scenario.getPopulation());
		cleanHouseholds.run(scenario.getHouseholds());

		// .. and make vehicles consistent
		CleanVehicles cleanVehicles = new CleanVehicles(scenario.getPopulation());
		cleanVehicles.run(scenario.getVehicles());

		// Cut transit
		StopSequenceCrossingPointFinder stopSequenceCrossingPointFinder = new DefaultStopSequenceCrossingPointFinder(
				extent);
		TransitScheduleCutter transitScheduleCutter = new TransitScheduleCutter(extent,
				stopSequenceCrossingPointFinder);
		transitScheduleCutter.run(scenario.getTransitSchedule());

		TransitVehiclesCutter transitVehiclesCutter = new TransitVehiclesCutter(scenario.getTransitSchedule());
		transitVehiclesCutter.run(scenario.getTransitVehicles());

		// Cut facilities
		CleanHomeFacilities cleanHomeFacilities = new CleanHomeFacilities(scenario.getPopulation());
		cleanHomeFacilities.run(scenario.getActivityFacilities());

		FacilitiesCutter facilitiesCutter = new FacilitiesCutter(extent, scenario.getPopulation());
		facilitiesCutter.run(scenario.getActivityFacilities(), true);

		// Cut network
		MinimumNetworkFinder minimumNetworkFinder = new MinimumNetworkFinder(extent, roadNetwork, numberOfThreads, 32);
		NetworkCutter networkCutter = new NetworkCutter(scenario, minimumNetworkFinder);
		Network network = scenario.getNetwork();
		networkCutter.run(network, modes);
		networkCutter.keepLargestConnectedPartPerMode(network, modes);

		// "Cut" config
		// (we need to reload it, because it has become locked at this point)
		config = ConfigUtils.loadConfig(cmd.getOptionStrict("config-path"));
		configurator.updateConfig(config);
		cmd.applyConfiguration(config);
		ConfigCutter configCutter = new ConfigCutter(prefix);
		configCutter.run(config);

		// Cutting preserves and trims routes. Skip the routing injector entirely when retaining them.
		boolean skipRouting = Boolean.parseBoolean(cmd.getOption("skip-routing").orElse("false"));

		if (!skipRouting) {
			InjectorBuilder routingBuilder = new InjectorBuilder(scenario, configurator)
					.addOverridingModule(new PopulationRouterModule(numberOfThreads, 100, true))
					.addOverridingModule(new CutterTravelTimeModule(eventData.getTravelTime()))
					.addOverridingModule(new TimeInterpretationModule());
			if (config.controller().getRoutingAlgorithmType() == org.matsim.core.config.groups.ControllerConfigGroup.RoutingAlgorithmType.SpeedyALT) {
				routingBuilder.addOverridingModule(new MemoryEfficientRoutingModule());
			}
			Injector routingInjector = routingBuilder.build();
			PopulationRouter router = routingInjector.getInstance(PopulationRouter.class);
			router.run(scenario.getPopulation());
		}
		// Also validate preserved routes when no routing was requested.
		CutterRouteValidator.check(scenario, modes);
		scenarioValidator.checkScenario(scenario);

		// Write scenario
		LinkRegionClassifier.clear(scenario.getNetwork());
		ScenarioWriter scenarioWriter = new ScenarioWriter(config, scenario, prefix);
		scenarioWriter.run(outputDirectory);
	}
}
