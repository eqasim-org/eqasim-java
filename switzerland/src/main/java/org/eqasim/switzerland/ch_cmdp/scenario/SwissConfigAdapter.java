package org.eqasim.switzerland.ch_cmdp.scenario;

import org.eqasim.switzerland.ch_cmdp.SwitzerlandConfigurator;
import org.eqasim.switzerland.ch_cmdp.routing.bike.BikeConfigGroup;
import org.eqasim.switzerland.ch_cmdp.routing.RoutingFilePaths;
import org.eqasim.switzerland.ch_cmdp.routing.walk.WalkConfigGroup;
import org.matsim.core.config.*;

import java.util.Arrays;
import java.util.List;
import java.util.function.Consumer;

public class SwissConfigAdapter {
    protected static Boolean hasCustomActivities = false;
    protected static List<String> activityTypes;

    protected static Boolean hasFreight = false;
    protected static double downsamplingRate = 1.0;
    protected static double replanningRate = 0.05;
    protected static double routingDistanceUtility = 0.0;
    protected static String prefix = "";

    protected static String carCostModel = "simple";

    protected static String penaltyRegionsFile = "";
    protected static String speedRegionsFile = "";
    protected static String speedsFile = "";
    protected static String countsFile = "";

    public static void run(String[] args, SwitzerlandConfigurator configurator, Consumer<Config> adapter)
            throws CommandLine.ConfigurationException {
        CommandLine cmd = new CommandLine.Builder(args) //
                .requireOptions("input-path", "output-path", "downsamplingRate", "replanningRate", "prefix") //
                .allowOptions("activity-list", "hasFreight", "carCostModel", "routeBikeInNetwork","routingDistanceUtility",
                              "countsFile", "penaltyRegionsFile", "speedsFile", "speedRegionsFile",
                              "walk-model", "walk-type", "walk-file", "bike-type", "bike-file", "bike-routed",
                              "walk-speed_m_s", "walk-distance-factor", "bike-speed_m_s", "bike-distance-factor",
                              "walk-v0_m_s", "walk-k", "walk-uphill_penalty", "walk-flat_grade", "walk-detour_factor") //
                .build();

        if (cmd.hasOption("activity-list")) {
            setCustomActivities(cmd.getOption("activity-list").get());
        }

        if (cmd.hasOption("hasFreight")) {
            hasFreight = cmd.getOption("hasFreight").get().equalsIgnoreCase("true");;
        }

        if (cmd.hasOption("routingDistanceUtility")) {
            routingDistanceUtility = Double.parseDouble(cmd.getOption("routingDistanceUtility").get());
        }

        if (cmd.hasOption("carCostModel")) {
            carCostModel = cmd.getOption("carCostModel").get();
        }

        if (cmd.hasOption("penaltyRegionsFile")) {
            penaltyRegionsFile = cmd.getOption("penaltyRegionsFile").get();
        }
        if (cmd.hasOption("speedRegionsFile")) {
            speedRegionsFile = cmd.getOption("speedRegionsFile").get();
        }

        if (cmd.hasOption("speedsFile")) {
            speedsFile = cmd.getOption("speedsFile").get();
        }
        if (cmd.hasOption("countsFile")) {
            countsFile = cmd.getOption("countsFile").get();
        }

        replanningRate = Double.parseDouble(cmd.getOptionStrict("replanningRate"));

        downsamplingRate = Double.parseDouble(cmd.getOptionStrict("downsamplingRate"));

        prefix = cmd.getOptionStrict("prefix");

        Config config = ConfigUtils.loadConfig(cmd.getOptionStrict("input-path"));
        configurator.updateConfig(config);
        setActiveModeParameters(cmd, config);
        adapter.accept(config);
        preserveActiveModeFileLocations(cmd, config);

        new ConfigWriter(config).write(cmd.getOptionStrict("output-path"));
    }

    /** Keep active-mode settings on this config, rather than in process-global adapter fields. */
    private static void setActiveModeParameters(CommandLine cmd, Config config) throws CommandLine.ConfigurationException {
        var walking = ConfigUtils.addOrGetModule(config, WalkConfigGroup.class);
        boolean existingBike = config.getModules().containsKey(BikeConfigGroup.GROUP_NAME);
        var cycling = ConfigUtils.addOrGetModule(config, BikeConfigGroup.class);
        if (!existingBike && config.routing().getNetworkModes().contains("bike")) cycling.setType(BikeConfigGroup.Type.network);
        if (cmd.hasOption("walk-type") && cmd.hasOption("walk-model"))
            throw new IllegalArgumentException("Use either walk-type or the older walk-model option");
        if (cmd.hasOption("bike-type") && cmd.hasOption("routeBikeInNetwork"))
            throw new IllegalArgumentException("Use either bike-type or the older routeBikeInNetwork option");
        if (cmd.hasOption("walk-model")) walking.setModel(cmd.getOptionStrict("walk-model"));
        if (cmd.hasOption("walk-type")) walking.setType(WalkConfigGroup.Type.valueOf(cmd.getOptionStrict("walk-type")));
        if (cmd.hasOption("walk-file")) {
            walking.getPrecomputed().setFile(cmd.getOptionStrict("walk-file"));
            if (!cmd.hasOption("walk-type") && !cmd.hasOption("walk-model")) walking.setType(WalkConfigGroup.Type.precomputed);
        }
        if (cmd.hasOption("bike-type")) cycling.setType(BikeConfigGroup.Type.valueOf(cmd.getOptionStrict("bike-type")));
        if (cmd.hasOption("routeBikeInNetwork")) cycling.setType(booleanOption(cmd, "routeBikeInNetwork")
                ? BikeConfigGroup.Type.network : BikeConfigGroup.Type.teleportation);
        if (cmd.hasOption("bike-file")) {
            cycling.getPrecomputed().setFile(cmd.getOptionStrict("bike-file"));
            if (!cmd.hasOption("bike-type") && !cmd.hasOption("routeBikeInNetwork")) cycling.setType(BikeConfigGroup.Type.precomputed);
        }
        if (cmd.hasOption("bike-routed")) {
            if (!cycling.isPrecomputed()) throw new IllegalArgumentException("bike-routed requires bike-type precomputed");
            cycling.getPrecomputed().setRouted(booleanOption(cmd, "bike-routed"));
        }
        var mobis = walking.getMobis();
        if (cmd.hasOption("walk-v0_m_s")) mobis.setV0MetersPerSecond(number(cmd, "walk-v0_m_s"));
        if (cmd.hasOption("walk-k")) mobis.setK(number(cmd, "walk-k"));
        if (cmd.hasOption("walk-uphill_penalty")) mobis.setUphillPenalty(number(cmd, "walk-uphill_penalty"));
        if (cmd.hasOption("walk-flat_grade")) mobis.setFlatGrade(number(cmd, "walk-flat_grade"));
        if (cmd.hasOption("walk-detour_factor")) mobis.setDetourFactor(number(cmd, "walk-detour_factor"));
        var walkTeleport = walking.getTeleportation(); var bikeTeleport = cycling.getTeleportation();
        if (cmd.hasOption("walk-speed_m_s")) walkTeleport.setSpeed(number(cmd, "walk-speed_m_s"));
        if (cmd.hasOption("walk-distance-factor")) walkTeleport.setDistanceFactor(number(cmd, "walk-distance-factor"));
        if (cmd.hasOption("bike-speed_m_s")) bikeTeleport.setSpeed(number(cmd, "bike-speed_m_s"));
        if (cmd.hasOption("bike-distance-factor")) bikeTeleport.setDistanceFactor(number(cmd, "bike-distance-factor"));
    }

    private static double number(CommandLine cmd, String name) throws CommandLine.ConfigurationException {
        return Double.parseDouble(cmd.getOptionStrict(name));
    }

    /** Omitted file options retain their resolved input locations when the output config moves directories. */
    private static void preserveActiveModeFileLocations(CommandLine cmd, Config config) throws CommandLine.ConfigurationException {
        if (!cmd.hasOption("walk-file")) {
            var file = ConfigUtils.addOrGetModule(config, WalkConfigGroup.class).getPrecomputed();
            file.setFile(RoutingFilePaths.relativeTo(file.getFile(), config, java.nio.file.Path.of(cmd.getOptionStrict("output-path"))));
        }
        if (!cmd.hasOption("bike-file")) {
            var file = ConfigUtils.addOrGetModule(config, BikeConfigGroup.class).getPrecomputed();
            file.setFile(RoutingFilePaths.relativeTo(file.getFile(), config, java.nio.file.Path.of(cmd.getOptionStrict("output-path"))));
        }
    }

    private static boolean booleanOption(CommandLine cmd, String name) throws CommandLine.ConfigurationException {
        String value = cmd.getOptionStrict(name);
        if (!value.equalsIgnoreCase("true") && !value.equalsIgnoreCase("false"))
            throw new IllegalArgumentException(name + " must be true or false");
        return Boolean.parseBoolean(value);
    }

    protected static void setCustomActivities(String activityList) {
        hasCustomActivities = true;
        activityTypes = Arrays.asList(activityList.split("\\s*,\\s*"));
    }
}
