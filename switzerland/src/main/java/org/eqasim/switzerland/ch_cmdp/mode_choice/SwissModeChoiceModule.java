package org.eqasim.switzerland.ch_cmdp.mode_choice;

import java.io.File;
import java.io.IOException;
import java.net.URL;
import java.util.Collection;
import java.util.List;
import java.util.Map;

import org.eqasim.core.components.calibration.CalibrationConfigGroup;
import org.eqasim.core.components.calibration.Optimizer;
import org.eqasim.core.components.calibration.OptimizerHandler;
import org.eqasim.core.components.calibration.VariablesWriter;
import org.eqasim.core.components.config.EqasimConfigGroup;
import org.eqasim.core.components.fast_calibration.AlphaCalibrator;
import org.eqasim.core.components.fast_calibration.AlphaCalibratorConfig;
import org.eqasim.core.components.fast_calibration.FastCalibration;
import org.eqasim.core.simulation.mode_choice.AbstractEqasimExtension;
import org.eqasim.core.simulation.mode_choice.ParameterDefinition;
import org.eqasim.core.simulation.mode_choice.parameters.ModeParameters;
import org.eqasim.switzerland.ch_cmdp.calibration.*;
import org.eqasim.switzerland.ch_cmdp.config.SwissPTZonesConfigGroup;
import org.eqasim.switzerland.ch_cmdp.mode_choice.constraints.AirportConstraint;
import org.eqasim.switzerland.ch_cmdp.mode_choice.constraints.BorderConstraint;
import org.eqasim.switzerland.ch_cmdp.mode_choice.constraints.LoopModesConstraint;
import org.eqasim.switzerland.ch_cmdp.mode_choice.constraints.RemoteWalkConstraint;
import org.eqasim.switzerland.ch_cmdp.mode_choice.costs.pt.SwissPtStageCostCalculator;
import org.eqasim.switzerland.ch_cmdp.mode_choice.utilities.predictors.*;
import org.eqasim.switzerland.ch_cmdp.utils.pricing.inputs.Authority;
import org.eqasim.switzerland.ch_cmdp.utils.pricing.inputs.NetworkOfDistances;
import org.eqasim.switzerland.ch_cmdp.utils.pricing.inputs.SBBDistanceReader;
import org.eqasim.switzerland.ch_cmdp.utils.pricing.inputs.ZonalReader;
import org.eqasim.switzerland.ch_cmdp.utils.pricing.inputs.ZonalRegistry;
import org.eqasim.switzerland.ch_cmdp.utils.pricing.inputs.Zone;
import org.eqasim.switzerland.ch_cmdp.utils.pricing.inputs.PricingDescriptionReader;
import org.eqasim.switzerland.ch_cmdp.mode_choice.costs.SwissCarCostModel;
import org.eqasim.switzerland.ch_cmdp.mode_choice.costs.SwissParkingCostModel;
import org.eqasim.switzerland.ch_cmdp.mode_choice.costs.SwissPtCostModel;
import org.eqasim.switzerland.ch_cmdp.mode_choice.costs.SwissWeissCarCostModel;
import org.eqasim.switzerland.ch_cmdp.mode_choice.parameters.SwissCmdpModeParameters;
import org.eqasim.switzerland.ch_cmdp.mode_choice.parameters.SwissCostParameters;
import org.eqasim.switzerland.ch_cmdp.mode_choice.utilities.estimators.SwissBikeDetailedUtilityEstimator;
import org.eqasim.switzerland.ch_cmdp.mode_choice.utilities.estimators.SwissCarDetailedUtilityEstimator;
import org.eqasim.switzerland.ch_cmdp.mode_choice.utilities.estimators.SwissCarPassengerDetailedUtilityEstimator;
import org.eqasim.switzerland.ch_cmdp.mode_choice.utilities.estimators.SwissPtDetailedUtilityEstimator;
import org.eqasim.switzerland.ch_cmdp.mode_choice.utilities.estimators.SwissWalkDetailedUtilityEstimator;
import org.eqasim.switzerland.ch_cmdp.mode_choice.utilities.mode_availability.SwissDetailedModeAvailability;
import org.matsim.api.core.v01.Scenario;
import org.matsim.contribs.discrete_mode_choice.replanning.TripListConverter;
import org.matsim.core.config.CommandLine;
import org.matsim.core.config.CommandLine.ConfigurationException;
import org.matsim.core.config.Config;
import org.matsim.core.config.ConfigGroup;
import org.matsim.core.controler.OutputDirectoryHierarchy;

import com.google.inject.Provides;
import com.google.inject.Singleton;
import com.opencsv.exceptions.CsvValidationException;


public class SwissModeChoiceModule extends AbstractEqasimExtension {
	private final CommandLine commandLine;

	static public final String CAR_COST_MODEL_NAME = "SwissCarCostModel";
	static public final String CAR_WEISS_COST_MODEL_NAME = "SwissWeissCarCostModel";
	static public final String PT_COST_MODEL_NAME = "SwissPtCostModel";//"SwissDetailedPtCostModel";

	static public final String MODE_AVAILABILITY_NAME = "SwissDetailedModeAvailability";
	static public final String CAR_ESTIMATOR_NAME = "SwissDetailedCarEstimator";
	static public final String BIKE_ESTIMATOR_NAME = "SwissDetailedBikeEstimator";
	static public final String PT_ESTIMATOR_NAME   = "SwissDetailedPtEstimator";
	static public final String WALK_ESTIMATOR_NAME = "SwissDetailedWalkEstimator";
	static public final String CP_ESTIMATOR_NAME = "SwissDetailedCpEstimator";

	static public final String LOOP_CONSTRAINT_NAME = "LoopModesConstraint";
	static public final String REMOTE_WALK_CONSTRAINT_NAME = "RemoteWalkConstraint";
	static public final String BORDER_CONSTRAINT_NAME = "BorderConstraint";
	static public final String AIRPORT_CONSTRAINT_NAME = "AirportConstraint";

	public SwissModeChoiceModule(CommandLine commandLine) {
		this.commandLine = commandLine;
	}

	@Override
	protected void installEqasimExtension() {

		bindTripConstraintFactory(LOOP_CONSTRAINT_NAME).to(LoopModesConstraint.Factory.class);
		bindTripConstraintFactory(REMOTE_WALK_CONSTRAINT_NAME).to(RemoteWalkConstraint.Factory.class);
		bindTripConstraintFactory(BORDER_CONSTRAINT_NAME).to(BorderConstraint.Factory.class);
		bindTripConstraintFactory(AIRPORT_CONSTRAINT_NAME).to(AirportConstraint.Factory.class);

		bindCostModel(CAR_COST_MODEL_NAME).to(SwissCarCostModel.class);
		bindCostModel(CAR_WEISS_COST_MODEL_NAME).to(SwissWeissCarCostModel.class);
		bindModeAvailability(MODE_AVAILABILITY_NAME).to(SwissDetailedModeAvailability.class);
		bindUtilityEstimator(CAR_ESTIMATOR_NAME).to(SwissCarDetailedUtilityEstimator.class);
		bindUtilityEstimator(BIKE_ESTIMATOR_NAME).to(SwissBikeDetailedUtilityEstimator.class);
		bindUtilityEstimator(PT_ESTIMATOR_NAME).to(SwissPtDetailedUtilityEstimator.class);
		bindUtilityEstimator(WALK_ESTIMATOR_NAME).to(SwissWalkDetailedUtilityEstimator.class);
		bindUtilityEstimator(CP_ESTIMATOR_NAME).to(SwissCarPassengerDetailedUtilityEstimator.class);

		bindCostModel(PT_COST_MODEL_NAME).to(SwissPtCostModel.class);

		bind(SwissPersonPredictor.class);
		bind(CarPassengerPredictor.class);
		bind(SwissCarPredictor.class);
		bind(SwissBikePredictor.class);
		bind(SwissPtRoutePredictor.class);

		bind(ModeParameters.class).to(SwissCmdpModeParameters.class).asEagerSingleton();

		// Calibration
		bind(Optimizer.class).to(CmdpOptimizer.class).asEagerSingleton();
		bind(VariablesWriter.class).to(CmdpVariablesWriter.class).asEagerSingleton();
		bind(OptimizerHandler.class).to(CmdpOptimizerHandler.class).asEagerSingleton();

		AlphaCalibratorConfig calConfig = AlphaCalibratorConfig.getOrCreate(getConfig());
		if (calConfig.isActivate()) {
			bind(FastCalibration.class).to(calibrationClass(calConfig.getLevel())).asEagerSingleton();
		}
	}

	static Class<? extends FastCalibration> calibrationClass(String setting) {
		String level = setting == null ? "" : setting.trim().toLowerCase(java.util.Locale.ROOT);
		if (level.startsWith("keep_canton:")) {
			KeepCantonAlphaCalibrator.parseCantons(setting);
			return KeepCantonAlphaCalibrator.class;
		}
		return switch (level) {
			case "global" -> GlobalAlphaCalibrator.class;
			case "canton" -> AlphaCantonCalibrator.class;
			case "cluster" -> AlphaClusterCalibrator.class;
			default -> throw new IllegalArgumentException("Unknown calibration level: " + setting);
		};
	}

	@Provides
	@Singleton
	public CmdpVariablesWriter provideCmdpVariablesWriter(){
		return new CmdpVariablesWriter();
	}

	@Provides
	@Singleton
	public SwissCmdpModeParameters provideSwissCmdpModeParameters(EqasimConfigGroup config, Config mainConfig)
			throws IOException, ConfigurationException {
		SwissCmdpModeParameters parameters = SwissCmdpModeParameters.buildDefault();

		if (config.getModeParametersPath() != null) {
			URL url = ConfigGroup.getInputFileURL(mainConfig.getContext(), config.getModeParametersPath());
			
			ParameterDefinition.applyFile(new File(url.getPath()), parameters);
		}

		ParameterDefinition.applyCommandLine("mode-parameter", commandLine, parameters);
		parameters.validateUtilityModel();
		return parameters;
	}

	@Provides
	@Singleton
	public SwissCostParameters provideCostParameters(EqasimConfigGroup config, Config mainConfig) {
		SwissCostParameters parameters = SwissCostParameters.buildDefault();

		if (config.getCostParametersPath() != null) {
			URL url = ConfigGroup.getInputFileURL(mainConfig.getContext(), config.getCostParametersPath());
			ParameterDefinition.applyFile(new File(url.getPath()), parameters);
		}

		ParameterDefinition.applyCommandLine("cost-parameter", commandLine, parameters);
		return parameters;
	}


	@Provides
	@Singleton
	public SwissParkingCostModel provideSwissParkingCostModel(SwissCostParameters parameters) {
		return new SwissParkingCostModel(parameters);
	}

	@Provides
	@Singleton
	public AlphaCantonCalibrator provideAlphaCantonCalibrator(Scenario scenario,
															  OutputDirectoryHierarchy outputHierarchy,
															  SwissCmdpModeParameters modeParameters,
															  TripListConverter tripListConverter,
															  EqasimConfigGroup eqasimConfigGroup) {
		AlphaCalibratorConfig calConfig = AlphaCalibratorConfig.getOrCreate(getConfig());

		String filePath = calConfig.getResolvedFilePath(getConfig());
		if (filePath.isEmpty()) {
			throw new IllegalArgumentException("You must provide the file path to the cantons mode share csv file when using canton level calibration.");
		}
		Map<String, Double> targetModeShares = Map.of(
				"car", calConfig.getCarModeShare(),
				"pt", calConfig.getPtModeShare(),
				"walk", calConfig.getWalkModeShare(),
				"bike", calConfig.getBikeModeShare(),
				"car_passenger", calConfig.getCarPassengerModeShare()
		);

		return new AlphaCantonCalibrator(scenario,outputHierarchy,targetModeShares, modeParameters,
				tripListConverter, calConfig.getCalibratedModes() ,calConfig.getBeta(), filePath, calConfig.isActivate(),
				eqasimConfigGroup);
	}

	@Provides
	@Singleton
	public AlphaClusterCalibrator provideAlphaClusterCalibrator(Scenario scenario,
															    OutputDirectoryHierarchy outputHierarchy,
															    SwissCmdpModeParameters modeParameters,
															    TripListConverter tripListConverter,
																EqasimConfigGroup eqasimConfigGroup) {
		AlphaCalibratorConfig calConfig = AlphaCalibratorConfig.getOrCreate(getConfig());

		String filePath = calConfig.getResolvedFilePath(getConfig());
		if (filePath.isEmpty()) {
			throw new IllegalArgumentException("You must provide the file path to the cantons mode share csv file when using canton level calibration.");
		}
		Map<String, Double> targetModeShares = Map.of(
				"car", calConfig.getCarModeShare(),
				"pt", calConfig.getPtModeShare(),
				"walk", calConfig.getWalkModeShare(),
				"bike", calConfig.getBikeModeShare(),
				"car_passenger", calConfig.getCarPassengerModeShare()
		);

		return new AlphaClusterCalibrator(scenario,outputHierarchy, targetModeShares, modeParameters,
				tripListConverter, calConfig.getCalibratedModes() ,calConfig.getBeta(), filePath, calConfig.isActivate(),
				eqasimConfigGroup);
	}

	@Provides
	@Singleton
	public GlobalAlphaCalibrator provideGlobalAlphaCalibrator(Scenario scenario,
												  OutputDirectoryHierarchy outputHierarchy,
												  ModeParameters modeParameters,
												  TripListConverter tripListConverter,
												  AlphaCalibratorConfig calConfig,
												  EqasimConfigGroup eqasimConfigGroup) {
		double beta = calConfig.getBeta();
		Map<String, Double> targetModeShares = Map.of(
				"car", calConfig.getCarModeShare(),
				"pt", calConfig.getPtModeShare(),
				"walk", calConfig.getWalkModeShare(),
				"bike", calConfig.getBikeModeShare(),
				"car_passenger", calConfig.getCarPassengerModeShare()
		);
		boolean isActivated = calConfig.isActivate();
		List<String> modesToCalibrate = calConfig.getCalibratedModes();
		return new GlobalAlphaCalibrator(scenario,outputHierarchy,modeParameters,tripListConverter,targetModeShares, modesToCalibrate, beta, isActivated, eqasimConfigGroup);
	}

	@Provides
	@Singleton
	public CmdpOptimizer provideCmdpOptimizer() {
		CalibrationConfigGroup calibrationConfig = CalibrationConfigGroup.getOrCreate(getConfig());
		return new CmdpOptimizer(calibrationConfig);
	}

	@Provides
	@Singleton
	public CmdpOptimizerHandler provideCmdpOptimizerHandler(OutputDirectoryHierarchy outputDirectoryHierarchy,
															EqasimConfigGroup eqasimConfigGroup, SwissCmdpModeParameters parameters,
															Optimizer optimizer) {
		CalibrationConfigGroup calibrationConfig = CalibrationConfigGroup.getOrCreate(getConfig());
		return new CmdpOptimizerHandler(calibrationConfig, outputDirectoryHierarchy, eqasimConfigGroup, parameters, optimizer);
	}

	// Loaded and merged before publication; predictors only read the shared registry.
	@Provides
	@Singleton
	public ZonalRegistry provideZonalRegistry(Config mainConfig) throws IOException, CsvValidationException {
		SwissPTZonesConfigGroup ptZonesConfig = SwissPTZonesConfigGroup.getOrCreate(getConfig());

		ZonalReader zonalReader = new ZonalReader();
		ZonalRegistry zonalRegistry = null;
		ZonalRegistry sbbZonalRegistry = null;

		if (ptZonesConfig.getZonePath() != null){
			URL url = ConfigGroup.getInputFileURL(mainConfig.getContext(), ptZonesConfig.getZonePath());
			File path = new File(url.getPath());
			Collection<Authority> authorities = zonalReader.readTarifNetworks(path);
			Collection<Zone> zones = zonalReader.readZones(path, authorities);
			zonalRegistry = new ZonalRegistry(authorities, zones);
		}
		else{
			throw new IOException("No input file detected to create the zonal registry.");
		}

		if (ptZonesConfig.getSBBDistancesPath() != null) {
			URL url = ConfigGroup.getInputFileURL(mainConfig.getContext(), ptZonesConfig.getSBBDistancesPath());
			File path = new File(url.getPath());
			Zone sbbZone = SBBDistanceReader.createZone(path);
			sbbZonalRegistry = SBBDistanceReader.createZonalRegistry(sbbZone);
			zonalRegistry.merge(sbbZonalRegistry);
		}
		else{
			throw new IOException("No input file detected to create the SBB network.");
		}

		return zonalRegistry;
	}

	// The distance table is populated by the reader and only queried during replanning.
	@Provides
	@Singleton
	public NetworkOfDistances provideNetworkOfDistances(Config mainConfig) throws IOException, CsvValidationException{
		SwissPTZonesConfigGroup ptZonesConfig = SwissPTZonesConfigGroup.getOrCreate(getConfig());

		NetworkOfDistances sbbNetwork = new NetworkOfDistances();

		if (ptZonesConfig.getSBBDistancesPath() != null){
			URL url = ConfigGroup.getInputFileURL(mainConfig.getContext(), ptZonesConfig.getSBBDistancesPath());
			File path = new File(url.getPath());
			sbbNetwork = SBBDistanceReader.createNetworkOfDistances(path);
		}
		else{
			throw new IOException("No input file detected to create the SBB network.");
		}

		return sbbNetwork;

	}

	// Pricing parameters are fixed after parsing; calculations keep per-trip state local.
	@Provides
	@Singleton
	public SwissPtStageCostCalculator provideSwissPtStageCostCalculator(Config mainConfig) throws Exception{
		SwissPTZonesConfigGroup ptZonesConfig = SwissPTZonesConfigGroup.getOrCreate(getConfig());

		SwissPtStageCostCalculator swissPtStageCostCalculator = new SwissPtStageCostCalculator();

		if (ptZonesConfig.getPricingDescriptionPath() != null){
			URL url = ConfigGroup.getInputFileURL(mainConfig.getContext(), ptZonesConfig.getPricingDescriptionPath());
			File path = new File(url.getPath());
			swissPtStageCostCalculator = PricingDescriptionReader.readPriceDescription(path);
		}

		return swissPtStageCostCalculator;
	}

}
