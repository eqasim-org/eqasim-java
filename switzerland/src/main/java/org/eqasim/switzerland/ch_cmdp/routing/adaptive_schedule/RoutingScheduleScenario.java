package org.eqasim.switzerland.ch_cmdp.routing.adaptive_schedule;

import org.matsim.api.core.v01.Scenario;
import org.matsim.api.core.v01.network.Network;
import org.matsim.api.core.v01.population.Population;
import org.matsim.core.config.Config;
import org.matsim.core.scenario.checkers.ScenarioChecker;
import org.matsim.facilities.ActivityFacilities;
import org.matsim.households.Households;
import org.matsim.lanes.Lanes;
import org.matsim.pt.transitSchedule.api.TransitSchedule;
import org.matsim.vehicles.Vehicles;
import java.util.List;


/** Read-only routing view; the live simulation retains its operating timetable. */
public record RoutingScheduleScenario(Scenario source, TransitSchedule schedule) implements Scenario {
        @Override public Config getConfig() { return source.getConfig(); }
        @Override public Network getNetwork() { return source.getNetwork(); }
        @Override public Population getPopulation() { return source.getPopulation(); }
        @Override public ActivityFacilities getActivityFacilities() { return source.getActivityFacilities(); }
        @Override public Vehicles getVehicles() { return source.getVehicles(); }
        @Override public Vehicles getTransitVehicles() { return source.getTransitVehicles(); }
        @Override public TransitSchedule getTransitSchedule() { return schedule; }
        @Override public Households getHouseholds() { return source.getHouseholds(); }
        @Override public Lanes getLanes() { return source.getLanes(); }
        @Override public Object getScenarioElement(String name) { return source.getScenarioElement(name); }
        @Override public void addScenarioElement(String name, Object value) { source.addScenarioElement(name, value); }
        @Override public void addScenarioChecker(ScenarioChecker checker) { source.addScenarioChecker(checker); }
        @Override public void removeScenarioChecker(ScenarioChecker checker) { source.removeScenarioChecker(checker); }
        @Override public List<ScenarioChecker> getScenarioCheckers() { return source.getScenarioCheckers(); }
        @Override public void checkConsistencyBeforeRun() { source.checkConsistencyBeforeRun(); }
        @Override public void checkConsistencyAfterRun() { source.checkConsistencyAfterRun(); }
    }