package org.eqasim.switzerland.ch_cmdp;

import java.io.IOException;
import org.eqasim.switzerland.ch_cmdp.runtime.SimulationRunner;
import org.matsim.core.config.CommandLine.ConfigurationException;

/**
 * Runs the Swiss Simulation with QSim or DSim.
 *
 * <p>Required: {@code --config-path PATH}. Relative scenario paths are resolved against that config.
 * MATSim parameters can be overridden with {@code --config:GROUP.PARAMETER VALUE}.
 *
 * <p>Engine selection: {@code controller.mobsim=dsim} in the config selects DSim directly.
 * Alternatively, {@code --use-dsim true} temporarily switches a QSim config to DSim.
 * The final output config retains the original configured engine. DSim uses timetable-based PT
 * without road buses and teleports bicycles unless network bicycle simulation is requested.
 *
 * <p>Optional arguments (boolean options take {@code true} or {@code false}):
 * <ul>
 *   <li>{@code --dsim-simulate-bikes}: default {@code false}. Simulate capacity-free bikes on an
 *       isolated network layer in DSim; the temporary layer is removed for final scenario export.</li>
 *   <li>{@code --teleport-bike}: default is obtained from the config. Teleport bikes at 4 m/s with distance factor 1.4, including with QSim.
 *       Conflicts with {@code --dsim-simulate-bikes true}; teleportation leaves the network intact.</li>
 *   <li>{@code --lighten-scenario}: default {@code true}. Remove unused attributes during the run;
 *       archive and restore removed person, household and link attributes before final export.</li>
 *   <li>{@code --memory-efficient-routing}: default {@code true}. Use optimized SpeedyALT routing.</li>
 *   <li>{@code --float-travel-times}: default {@code true}. Share compact float travel-time storage.</li>
 *   <li>{@code --analysis-only-scoring}: default {@code true}. Skip conventional scoring for compatible
 *       QSim DMC configurations; DSim retains its scoring setup.</li>
 *   <li>{@code --cache-pt-routes}: default {@code false}. Enable the PT itinerary cache;
 *       its budget and time tolerance are configured in the PT cache config module.</li>
 *   <li>{@code --useRustRouter}: default {@code false}. Use the native Rust scheduled PT router.
 *       Preprocessing runs in the background; mode-choice workers share the immutable timetable.
 *       Compatible with the PT itinerary cache. Uses a supplied/bundled library, otherwise installs
 *       a cached compiled release or clones/builds the pinned source (swissRustRouting settings).
 *       Automatic installation and preprocessing run in the background.</li>
 *   <li>{@code --mode-parameter:NAME VALUE} and {@code --cost-parameter:NAME VALUE}:
 *       override mode-choice and cost coefficients.</li>
 *   <li>{@code --samplingRateForPT VALUE}: multiply transit vehicle PCU equivalents by this factor.</li>
 *   <li>{@code --preventwaitingtoentertraffic y}: enable QSim flow-capacity easing for link entry
 *       (PCU threshold 1.0). DSim does not implement this feature.</li>
 * </ul>
 *
 * <p>Preprocessing adaptations are restored at normal shutdown before final scenario writers.
 * Initial preparation fills only missing or incompatible trip routes, including network bike
 * routes when enabled. DSim first clears every bike route to prepare it for the chosen bike behavior;
 * other complete trips are preserved. Teleported bikes require no network search during simulation.
 * Before final export, missing bike network routes are filled if the original configuration routes bikes
 * on the network, so the exported plans can be used without a separate bike-routing preparation step.
 * Final config export restores the original engine settings while preserving simulation updates.
 * {@code run_config.xml} records the runtime settings, including temporary adaptations.
 */
public class RunSimulation {
    public static void main(String[] args) throws ConfigurationException, IOException {
        SimulationRunner.run(args);
    }
}
