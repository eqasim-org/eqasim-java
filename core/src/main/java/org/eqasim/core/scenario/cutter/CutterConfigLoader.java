package org.eqasim.core.scenario.cutter;

import org.eqasim.core.simulation.EqasimConfigurator;
import org.matsim.core.config.CommandLine;
import org.matsim.core.config.CommandLine.ConfigurationException;
import org.matsim.core.config.Config;
import org.matsim.core.config.ConfigUtils;

/** Loads an independent config without reusing the running scenario's typed modules. */
public final class CutterConfigLoader {
    private CutterConfigLoader() {}

    public static Config load(CommandLine commandLine) throws ConfigurationException {
        // updateConfig copies file parameters into the configurator's registered objects.
        // A fresh configurator prevents aliasing or appending to previously loaded sets.
        var configurator = EqasimConfigurator.getInstance(commandLine);
        var config = ConfigUtils.loadConfig(commandLine.getOptionStrict("config-path"));
        configurator.updateConfig(config);
        return config;
    }
}
