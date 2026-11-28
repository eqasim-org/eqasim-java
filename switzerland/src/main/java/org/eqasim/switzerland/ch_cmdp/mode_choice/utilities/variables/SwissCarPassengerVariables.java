package org.eqasim.switzerland.ch_cmdp.mode_choice.utilities.variables;

import org.eqasim.core.simulation.mode_choice.utilities.variables.BaseVariables;


public class SwissCarPassengerVariables implements BaseVariables {
    final public double travelTime_min;
    final public double euclideanDistance_km;
    final public double accessEgressTime_min;
    final public double distance_km;

    public SwissCarPassengerVariables(double travelTime_min, double euclideanDistance_km, double accessEgressTime_min) {
        this(travelTime_min, euclideanDistance_km, accessEgressTime_min, euclideanDistance_km);
    }

    public SwissCarPassengerVariables(double travelTime_min, double euclideanDistance_km, double accessEgressTime_min,
                                     double distance_km) {
        this.travelTime_min = travelTime_min;
        this.euclideanDistance_km = euclideanDistance_km;
        this.accessEgressTime_min = accessEgressTime_min;
        this.distance_km = distance_km;
    }
}
