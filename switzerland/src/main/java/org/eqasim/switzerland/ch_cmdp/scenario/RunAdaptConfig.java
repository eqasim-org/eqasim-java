package org.eqasim.switzerland.ch_cmdp.scenario;

import org.eqasim.core.components.config.EqasimConfigGroup;
import org.eqasim.core.components.network_calibration.NetworkCalibrationConfigGroup;
import org.eqasim.core.simulation.mode_choice.EqasimModeChoiceModule;
import org.eqasim.switzerland.ch_cmdp.SwitzerlandConfigurator;
import org.eqasim.switzerland.ch_cmdp.mode_choice.SwissModeChoiceModule;
import org.eqasim.switzerland.ch_cmdp.mode_choice.constraints.AirportConstraint;
import org.eqasim.switzerland.ch_cmdp.mode_choice.constraints.RemoteWalkConstraint;
import org.matsim.api.core.v01.TransportMode;
import org.matsim.contribs.discrete_mode_choice.modules.config.DiscreteModeChoiceConfigGroup;
import org.matsim.contribs.discrete_mode_choice.modules.config.MultinomialLogitSelectorConfigGroup;
import org.matsim.core.config.CommandLine;
import org.matsim.core.config.CommandLine.ConfigurationException;
import org.matsim.core.config.Config;
import org.matsim.core.config.ConfigUtils;
import org.eqasim.switzerland.ch_cmdp.walk.WalkConfigGroup;
import org.matsim.core.config.groups.*;
import org.matsim.core.config.groups.QSimConfigGroup.VehiclesSource;
import org.matsim.core.config.groups.ReplanningConfigGroup.StrategySettings;
import org.matsim.core.config.groups.RoutingConfigGroup.TeleportedModeParams;
import org.matsim.core.config.groups.ScoringConfigGroup.ActivityParams;
import org.matsim.core.config.groups.ScoringConfigGroup.ModeParams;
import org.matsim.core.replanning.strategies.DefaultPlanStrategiesModule.DefaultSelector;
import org.matsim.core.replanning.strategies.DefaultPlanStrategiesModule.DefaultStrategy;
import org.matsim.pt.config.TransitRouterConfigGroup;

import java.util.*;

public class RunAdaptConfig {

	private static double storageCapExponent = 1.0; // This is the old value: 0.75. It is no longer accepted in MATSim 2026

	static public void main(String[] args) throws ConfigurationException {
		CommandLine cmd = new CommandLine.Builder(args).allowAnyOption(true).build();
		SwissConfigAdapter.run(args, new SwitzerlandConfigurator(cmd), RunAdaptConfig::adaptConfiguration);
	}

	static public void adaptConfiguration(Config config) {

		ReplanningConfigGroup replanningConfigGroup = config.replanning();
		if (SwissConfigAdapter.hasFreight) {
			StrategySettings freightStrategy = new StrategySettings();
			freightStrategy.setStrategyName(DefaultStrategy.ReRoute);
			freightStrategy.setWeight(SwissConfigAdapter.replanningRate);
			freightStrategy.setSubpopulation("freight");
			replanningConfigGroup.addStrategySettings(freightStrategy);

			StrategySettings selectorStrategy = new StrategySettings();
			selectorStrategy.setStrategyName(DefaultSelector.KeepLastSelected);
			selectorStrategy.setWeight(1.0 - SwissConfigAdapter.replanningRate);
			selectorStrategy.setSubpopulation("freight");
			replanningConfigGroup.addStrategySettings(selectorStrategy);
		}

		// Cross border agents should not replan their mode
		StrategySettings crossborderStrategy = new StrategySettings();
		crossborderStrategy.setStrategyName(DefaultStrategy.ReRoute);
		crossborderStrategy.setWeight(SwissConfigAdapter.replanningRate);
		crossborderStrategy.setSubpopulation("crossborder");
		replanningConfigGroup.addStrategySettings(crossborderStrategy);

		StrategySettings crossBorderStrategy = new StrategySettings();
		crossBorderStrategy.setStrategyName(DefaultSelector.KeepLastSelected);
		crossBorderStrategy.setWeight(1.0 - SwissConfigAdapter.replanningRate);
		crossBorderStrategy.setSubpopulation("crossborder");
		replanningConfigGroup.addStrategySettings(crossBorderStrategy);

		// Adding reroute for all other subpopulations
		StrategySettings generalStrategy = new StrategySettings();
		generalStrategy.setStrategyName(DefaultStrategy.ReRoute);
		generalStrategy.setWeight(SwissConfigAdapter.replanningRate);
		replanningConfigGroup.addStrategySettings(generalStrategy);

		// Calculate total weight for reroute and DMC strategies
		double dmcAndRerouteRates = SwissConfigAdapter.replanningRate;
		for (StrategySettings strategy : replanningConfigGroup.getStrategySettings()) {
			if ("DiscreteModeChoice".equals(strategy.getStrategyName())) {
				dmcAndRerouteRates += strategy.getWeight();
			}
		}

		// Adjust KeepLastSelected weight for general subpopulation
		for (StrategySettings strategy : replanningConfigGroup.getStrategySettings()) {
			if (DefaultSelector.KeepLastSelected.equals(strategy.getStrategyName()) && strategy.getSubpopulation() == null) {
				strategy.setWeight(1.0 - dmcAndRerouteRates);
				break;
			}
		}
		// set the main mode in qsim to car and truck
		QSimConfigGroup qsimConfigGroup = config.qsim();
		qsimConfigGroup.setMainModes(Arrays.asList(TransportMode.car, "truck"));

		// downsampling adjustments
		if (SwissConfigAdapter.downsamplingRate < 1.0) {
			// adjust the flow and storage capacities based on
			// the work from T.W. Nicolai Using MATSim as a travel model plug-in to UrbanSim
			// VSP Working Paper (2012), pp. 12-29 TU Berlin, Transport Systems Planning
			qsimConfigGroup.setFlowCapFactor(SwissConfigAdapter.downsamplingRate);
			qsimConfigGroup.setStorageCapFactor(Math.pow(SwissConfigAdapter.downsamplingRate, RunAdaptConfig.storageCapExponent));
		}

		// Register additional activity types without activity-duration scoring, as in the base config.
		List<String> NEW_ACTIVITY_TYPES  = Arrays.asList("home_secondary", "work_secondary", "education_secondary", "border",
				AirportConstraint.AIRPORT_ACTIVITY);
		ScoringConfigGroup scoringConfig0 = config.scoring();

		for (String activityType : NEW_ACTIVITY_TYPES) {
			@SuppressWarnings("deprecation")
			ActivityParams activityParams = scoringConfig0.getActivityParams(activityType);

			if (activityParams == null) {
				activityParams = new ActivityParams(activityType);
				config.scoring().addActivityParams(activityParams);
			}

			activityParams.setScoringThisActivityAtAll(false);
		}

		EqasimConfigGroup eqasimConfig = EqasimConfigGroup.get(config);

		List<String> LOOP_MODES = new ArrayList<>(Arrays.asList("walk_loop", "pt_loop", "bike_loop", "car_loop", "car_passenger_loop"));

		// set mode choice model estimators and cost models
		eqasimConfig.setEstimator(TransportMode.car, SwissModeChoiceModule.CAR_ESTIMATOR_NAME);
		eqasimConfig.setEstimator(TransportMode.bike, SwissModeChoiceModule.BIKE_ESTIMATOR_NAME);
		eqasimConfig.setEstimator(TransportMode.pt, SwissModeChoiceModule.PT_ESTIMATOR_NAME);
		eqasimConfig.setEstimator(TransportMode.walk, SwissModeChoiceModule.WALK_ESTIMATOR_NAME);
		eqasimConfig.setEstimator("car_passenger", SwissModeChoiceModule.CP_ESTIMATOR_NAME);

		if (SwissConfigAdapter.carCostModel.equals("simple")) {
			eqasimConfig.setCostModel(TransportMode.car, SwissModeChoiceModule.CAR_COST_MODEL_NAME);
		} else if (SwissConfigAdapter.carCostModel.equals("weiss")) {
			eqasimConfig.setCostModel(TransportMode.car, SwissModeChoiceModule.CAR_WEISS_COST_MODEL_NAME);
		} else {
			throw new IllegalArgumentException("Unknown car passenger cost model: " + SwissConfigAdapter.carCostModel);
		}
		eqasimConfig.setCostModel(TransportMode.pt, SwissModeChoiceModule.PT_COST_MODEL_NAME);

		// also adding loop modes that should not be considered for mode choice
		for (String mode : LOOP_MODES) {
			eqasimConfig.setEstimator(mode, EqasimModeChoiceModule.ZERO_ESTIMATOR_NAME);
		}
		for (String mode : LOOP_MODES) {
			eqasimConfig.setCostModel(mode, EqasimModeChoiceModule.ZERO_COST_MODEL_NAME);
		}
		// remote walk
		eqasimConfig.setEstimator(RemoteWalkConstraint.REMOTE_MODE, EqasimModeChoiceModule.ZERO_ESTIMATOR_NAME);
		eqasimConfig.setCostModel(RemoteWalkConstraint.REMOTE_MODE, EqasimModeChoiceModule.ZERO_COST_MODEL_NAME);

		DiscreteModeChoiceConfigGroup dmcConfig = (DiscreteModeChoiceConfigGroup) config.getModules()
				.get(DiscreteModeChoiceConfigGroup.GROUP_NAME);
		dmcConfig.getDefaultModeAvailabilityConfig().getAvailableModes().add("car_passenger");
		dmcConfig.getCarModeAvailabilityConfig().getAvailableModes().add("car_passenger");
		dmcConfig.setModeAvailability(SwissModeChoiceModule.MODE_AVAILABILITY_NAME);
		Collection<String> cachedModes = dmcConfig.getCachedModes();
		for (String mode : LOOP_MODES) {
			cachedModes.add(mode);
		}
		cachedModes.add(RemoteWalkConstraint.REMOTE_MODE);
		dmcConfig.setCachedModes(cachedModes);

		// set fixed randoms
		MultinomialLogitSelectorConfigGroup MNLConfig = dmcConfig.getMultinomialLogitSelectorConfig();
		MNLConfig.setRandomNumbers(MultinomialLogitSelectorConfigGroup.RandomNumbers.fixed);

		// tourFilter:TourLength: set maximumLength to 8 instead of default 10
		dmcConfig.getTourLengthFilterConfigGroup().setMaximumLength(8);

		// adjust routing parameters
		eqasimConfig.setRoutingDistanceUtility(SwissConfigAdapter.routingDistanceUtility);

		RoutingConfigGroup routingConfig  = config.routing();
		routingConfig.setRoutingRandomness(3.0);

		RoutingConfigGroup.TeleportedModeParams walkParams = routingConfig.getOrCreateModeRoutingParams(TransportMode.walk);
		walkParams.setBeelineDistanceFactor(1.3);
		walkParams.setTeleportedModeSpeed(1.3);

		TravelTimeCalculatorConfigGroup ttcConfig = config.travelTimeCalculator();
		ttcConfig.setTravelTimeGetterType("average");
		// if routing bike in the network, we include it in the routing module
		if (SwissConfigAdapter.routeBikeInNetwork) {
			List<String> networkModes = new ArrayList<>(routingConfig.getNetworkModes());
			if (!networkModes.contains(TransportMode.bike)) {
				networkModes.add(TransportMode.bike);
				routingConfig.setNetworkModes(networkModes);
	    	}
			routingConfig.removeTeleportedModeParams(TransportMode.bike);
			// If routing bike in the network, we need to change qsim link dynamics to seepageQ
			qsimConfigGroup.setLinkDynamics(QSimConfigGroup.LinkDynamics.SeepageQ);
			qsimConfigGroup.setSeepModes(Collections.singletonList(TransportMode.bike));
			qsimConfigGroup.setSeepModeStorageFree(true);
			// ttcConfig.getAnalyzedModes().add(TransportMode.bike);
			qsimConfigGroup.setMainModes(Arrays.asList(TransportMode.car, TransportMode.bike, "truck"));
		} else {
			// if not routing bike in the network, we set the beeline factor and speed for bike mode
			RoutingConfigGroup.TeleportedModeParams bikeParams = routingConfig.getOrCreateModeRoutingParams(TransportMode.bike);
			bikeParams.setBeelineDistanceFactor(1.4);
			bikeParams.setTeleportedModeSpeed(4.0);
		}

		//loop modes
		ScoringConfigGroup scoringConfig = config.scoring();
		List<String> allModes = new ArrayList<>(LOOP_MODES);
		allModes.add(RemoteWalkConstraint.REMOTE_MODE);
		for (String mode : allModes) {
			ModeParams modeParams = scoringConfig.getOrCreateModeParams(mode);
			modeParams.setConstant(0.0);
			modeParams.setMarginalUtilityOfDistance(0.0);
			modeParams.setMarginalUtilityOfTraveling(-1.0);
			modeParams.setMonetaryDistanceRate(0.0);

			TeleportedModeParams modeParams2 = routingConfig.getOrCreateModeRoutingParams(mode);
			modeParams2.setBeelineDistanceFactor(1.0);
			if (mode.contains("walk")) {
				modeParams2.setTeleportedModeSpeed(1.3);
			} else if (mode.equals("bike_loop")){
				modeParams2.setTeleportedModeSpeed(4.0);
			} else if (mode.equals("car_loop")){
				modeParams2.setTeleportedModeSpeed(1000.0);
			} else {
				modeParams2.setTeleportedModeSpeed(1000.0);
			}
		}

		// set trip constraints (to remove car passenger constraint)
		dmcConfig.setTripConstraints(Arrays.asList("OutsideConstraint", "TransitWalk",
									SwissModeChoiceModule.LOOP_CONSTRAINT_NAME,
									SwissModeChoiceModule.REMOTE_WALK_CONSTRAINT_NAME,
									SwissModeChoiceModule.BORDER_CONSTRAINT_NAME,
									SwissModeChoiceModule.AIRPORT_CONSTRAINT_NAME));

		// adapting Scoring config with custom activities
		if (SwissConfigAdapter.hasCustomActivities) {
			for (String activityType : SwissConfigAdapter.activityTypes) {
				@SuppressWarnings("deprecation")
				ScoringConfigGroup.ActivityParams activityParams = scoringConfig.getActivityParams(activityType);

				if (activityParams == null) {
					activityParams = new ScoringConfigGroup.ActivityParams(activityType);
					config.scoring().addActivityParams(activityParams);
				}

				activityParams.setScoringThisActivityAtAll(false);
			}
		}

		// Vehicles
		QSimConfigGroup qsimConfig = config.qsim();
		qsimConfig.setVehiclesSource(VehiclesSource.fromVehiclesData);
		VehiclesConfigGroup vehiclesConfig = config.vehicles();
		vehiclesConfig.setVehiclesFile(SwissConfigAdapter.prefix + "vehicles.xml.gz");

		// transit router
		TransitRouterConfigGroup transitRouterParams = config.transitRouter();
		transitRouterParams.setAdditionalTransferTime(5.0);
		transitRouterParams.setDirectWalkFactor(3.0);
		transitRouterParams.setMaxBeelineWalkConnectionDistance(300.0);
		transitRouterParams.setSearchRadius(1000.0);
		transitRouterParams.setExtensionRadius(400.0);

		// Network calibration
		NetworkCalibrationConfigGroup netCalibConfig = NetworkCalibrationConfigGroup.getOrCreate(config);
		if (!SwissConfigAdapter.countsFile.isEmpty()){ netCalibConfig.setCountsFile(SwissConfigAdapter.countsFile);}
		if (!SwissConfigAdapter.countSpecialRegionPath.isEmpty()){ netCalibConfig.getCostCalibrationConfigGroup().setSpecialRegionPath(SwissConfigAdapter.countSpecialRegionPath);}
		if (!SwissConfigAdapter.speedsFile.isEmpty()){ netCalibConfig.getFreeSpeedCalibrationConfigGroup().setObservedTripsFile(SwissConfigAdapter.speedsFile);}
		if (!SwissConfigAdapter.speedsSpecialRegionPath.isEmpty()){ netCalibConfig.getFreeSpeedCalibrationConfigGroup().setSpecialRegionPath(SwissConfigAdapter.speedsSpecialRegionPath);}

		// walking module
		WalkConfigGroup walking = ConfigUtils.addOrGetModule(config, WalkConfigGroup.class);
		walking.setModel(SwissConfigAdapter.walkModel);
		walking.setK(SwissConfigAdapter.walkK);
		walking.setV0MetersPerSecond(SwissConfigAdapter.walkV0);
		walking.setUphillPenalty(SwissConfigAdapter.walkUphillPenalty);
		walking.setFlatGrade(SwissConfigAdapter.walkFlatGrade);
		walking.setDetourFactor(SwissConfigAdapter.walkDetourFactor);
	}

}
