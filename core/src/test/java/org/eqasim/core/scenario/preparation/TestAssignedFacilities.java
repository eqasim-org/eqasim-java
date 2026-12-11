package org.eqasim.core.scenario.preparation;

import java.util.Set;

import org.eqasim.core.scenario.cutter.network.RoadNetwork;
import org.eqasim.core.scenario.cutter.outside.OutsideActivityAdapter;
import org.junit.Test;
import org.matsim.api.core.v01.Coord;
import org.matsim.api.core.v01.Id;
import org.matsim.api.core.v01.Scenario;
import org.matsim.core.config.ConfigUtils;
import org.matsim.core.scenario.ScenarioUtils;
import org.matsim.facilities.ActivityFacilityImpl;

import static org.junit.Assert.*;

public class TestAssignedFacilities {
    private Scenario fixture() {
        var scenario = ScenarioUtils.createScenario(ConfigUtils.createConfig());
        var network = scenario.getNetwork();
        var factory = network.getFactory();
        var a = factory.createNode(Id.createNodeId("a"), new Coord(0, 0));
        var b = factory.createNode(Id.createNodeId("b"), new Coord(100, 0));
        network.addNode(a); network.addNode(b);
        for (String id : new String[] {"in", "out", "car-only"}) {
            var link = factory.createLink(Id.createLinkId(id), id.equals("out") ? b : a,
                    id.equals("out") ? a : b);
            link.setAllowedModes(id.equals("car-only") ? Set.of("car") : Set.of("car", "truck"));
            link.setLength(100); link.setFreespeed(10);
            link.getAttributes().putAttribute("osm:way:highway", "residential");
            network.addLink(link);
        }
        facility(scenario, "source", "in", new Coord(50, -1));
        facility(scenario, "sink", "out", new Coord(50, 1));
        return scenario;
    }

    private ActivityFacilityImpl facility(Scenario scenario, String id, String link, Coord coord) {
        var facilities = scenario.getActivityFacilities();
        var facility = (ActivityFacilityImpl) facilities.getFactory().createActivityFacility(
                Id.create(id, org.matsim.facilities.ActivityFacility.class), coord);
        if (link != null) facility.setLinkId(Id.createLinkId(link));
        facilities.addActivityFacility(facility);
        return facility;
    }

    @Test public void overlappingDirectionsKeepTheirAssignedLinks() throws InterruptedException {
        var scenario = fixture();
        var road = new RoadNetwork(scenario.getNetwork());
        new FacilityPlacement(2, 1, road, link -> true).run(scenario.getActivityFacilities());
        assertEquals(Id.createLinkId("in"), scenario.getActivityFacilities().getFacilities()
                .get(Id.create("source", org.matsim.facilities.ActivityFacility.class)).getLinkId());
        assertEquals(Id.createLinkId("out"), scenario.getActivityFacilities().getFacilities()
                .get(Id.create("sink", org.matsim.facilities.ActivityFacility.class)).getLinkId());
    }

    @Test public void assignedMotorwayLinksDoNotRequireFallbackCandidates() throws InterruptedException {
        var scenario = fixture();
        new FacilityPlacement(1, 1, new RoadNetwork(scenario.getNetwork()), link -> false)
                .run(scenario.getActivityFacilities());
    }

    @Test public void missingAssignmentIsStillPlaced() throws InterruptedException {
        var scenario = fixture();
        var missing = facility(scenario, "missing", null, new Coord(50, 0));
        new FacilityPlacement(1, 10, new RoadNetwork(scenario.getNetwork()), link -> link.getId().toString().equals("in"))
                .run(scenario.getActivityFacilities());
        assertEquals(Id.createLinkId("in"), missing.getLinkId());
    }

    @Test public void invalidExplicitLinkFailsWithoutResnapping() throws InterruptedException {
        var scenario = fixture();
        facility(scenario, "invalid", "absent", new Coord(50, 0));
        assertThrows(IllegalArgumentException.class, () -> new FacilityPlacement(1, 10,
                new RoadNetwork(scenario.getNetwork()), link -> true).run(scenario.getActivityFacilities()));
    }

    @Test public void freightKeepsFacilityIdentityAndActivityLinks() throws InterruptedException {
        var scenario = fixture();
        var factory = scenario.getPopulation().getFactory();
        var person = factory.createPerson(Id.createPersonId("freight"));
        person.getAttributes().putAttribute("isFreight", true);
        var plan = factory.createPlan();
        var activity = factory.createActivityFromCoord("freight_loading", new Coord(50, -1));
        activity.setFacilityId(Id.create("source", org.matsim.facilities.ActivityFacility.class));
        activity.setLinkId(Id.createLinkId("in"));
        plan.addActivity(activity); person.addPlan(plan); scenario.getPopulation().addPerson(person);
        new FreightAssignment(scenario.getNetwork(), scenario.getActivityFacilities()).run(scenario.getPopulation());
        new LinkAssignment(scenario.getActivityFacilities()).run(scenario.getPopulation());
        assertEquals("source", activity.getFacilityId().toString());
        assertEquals(Id.createLinkId("in"), activity.getLinkId());
        activity.setLinkId(Id.createLinkId("out"));
        assertThrows(IllegalArgumentException.class, () -> new LinkAssignment(scenario.getActivityFacilities())
                .run(scenario.getPopulation()));
        activity.setLinkId(null);
        new LinkAssignment(scenario.getActivityFacilities()).run(scenario.getPopulation());
        assertEquals(Id.createLinkId("in"), activity.getLinkId());
    }

    @Test public void cuttingKeepsAnExistingOutsideFacilityOnItsValidLink() {
        var scenario = fixture();
        var factory = scenario.getPopulation().getFactory();
        var person = factory.createPerson(Id.createPersonId("outside"));
        var plan = factory.createPlan();
        var activity = factory.createActivityFromCoord("outside", new Coord(50, -1));
        activity.setFacilityId(Id.create("source", org.matsim.facilities.ActivityFacility.class));
        activity.setLinkId(Id.createLinkId("in"));
        plan.addActivity(activity); person.addPlan(plan); scenario.getPopulation().addPerson(person);
        new OutsideActivityAdapter(new RoadNetwork(scenario.getNetwork())).run(scenario.getPopulation(), scenario.getActivityFacilities());
        assertEquals("source", activity.getFacilityId().toString());
        assertEquals(Id.createLinkId("in"), activity.getLinkId());
        assertEquals(2, scenario.getActivityFacilities().getFacilities().size());
    }
}
