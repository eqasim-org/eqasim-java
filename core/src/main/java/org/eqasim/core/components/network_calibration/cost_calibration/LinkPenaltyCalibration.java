package org.eqasim.core.components.network_calibration.cost_calibration;

import org.matsim.api.core.v01.network.Link;
import org.matsim.core.controler.listener.IterationEndsListener;
import org.matsim.core.controler.listener.IterationStartsListener;
import org.matsim.core.controler.listener.ShutdownListener;

/** The selected penalty implementation, shared by routing and freespeed calibration. */
public interface LinkPenaltyCalibration extends IterationStartsListener, IterationEndsListener, ShutdownListener {
    double computePenalty(Link link);
    void disable();
    void enable();
}
