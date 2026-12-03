package org.eqasim.switzerland.ch_cmdp.mode_choice.utilities.estimators;

import static org.junit.Assert.*;
import static org.mockito.Mockito.*;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.List;
import java.util.Map;
import org.eqasim.core.components.calibration.VariablesWriter;
import org.eqasim.core.simulation.mode_choice.ParameterDefinition;
import org.eqasim.core.simulation.mode_choice.utilities.UtilityEstimator;
import org.eqasim.core.simulation.mode_choice.utilities.EqasimUtilityEstimator;
import org.eqasim.core.simulation.mode_choice.epsilon.EpsilonProvider;
import org.eqasim.core.simulation.policies.utility.UtilityPenalty;
import org.eqasim.core.simulation.mode_choice.utilities.predictors.*;
import org.eqasim.core.simulation.mode_choice.utilities.variables.*;
import org.eqasim.switzerland.ch_cmdp.mode_choice.costs.SwissParkingCostModel;
import org.eqasim.switzerland.ch_cmdp.mode_choice.parameters.*;
import org.eqasim.switzerland.ch_cmdp.mode_choice.utilities.predictors.*;
import org.eqasim.switzerland.ch_cmdp.mode_choice.utilities.variables.*;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.matsim.api.core.v01.Coord;
import org.matsim.api.core.v01.Id;
import org.matsim.contribs.discrete_mode_choice.model.DiscreteModeChoiceTrip;
import org.matsim.contribs.discrete_mode_choice.model.trip_based.candidates.TripCandidate;
import org.matsim.contribs.discrete_mode_choice.model.estimation.CachedTripEstimator;
import org.matsim.core.router.TripRouter;
import org.matsim.core.config.ConfigUtils;
import org.matsim.core.scenario.ScenarioUtils;
import org.matsim.core.utils.timing.TimeInterpretation;
import org.matsim.core.population.PopulationUtils;
import org.matsim.utils.objectattributes.attributable.AttributesImpl;

public class TestCurrentUtilityModel {
    @Rule public TemporaryFolder temporary = new TemporaryFolder();
    private static final String FIXTURE = "/org/eqasim/switzerland/ch_cmdp/mode_choice/utility-model-v2.json";

    @Test public void matchesSharedPythonFormulationForAllModesAndBoundaryCases() throws Exception {
        var fixture = fixture();
        var parameters = parameters(fixture);
        int count = 0;
        for (var sample : fixture.get("cases")) {
            var f = sample.get("features");
            var factory = PopulationUtils.getFactory();
            var person = factory.createPerson(Id.createPersonId("p" + count));
            var origin = factory.createActivityFromCoord(f.get("originType").asText(), new Coord(0, 0));
            var destination = factory.createActivityFromCoord(f.get("destinationType").asText(), new Coord(n(f, "distance") * 1000, 0));
            if (!f.get("originQuality").isNull()) origin.getAttributes().putAttribute("ovgk", f.get("originQuality").asText());
            if (!f.get("destinationQuality").isNull()) destination.getAttributes().putAttribute("ovgk", f.get("destinationQuality").asText());
            destination.getAttributes().putAttribute("municipalityType", f.get("municipality").asText());
            destination.getAttributes().putAttribute("municipalityId", f.get("municipalityId").asText());
            for (String density : List.of("employeeDensity", "companiesDensity", "populationDensity"))
                destination.getAttributes().putAttribute(density, n(f, density));
            var trip = new DiscreteModeChoiceTrip(origin, destination, "car", List.of(), 0, 1, count, new AttributesImpl());
            var pv = new SwissPersonVariables(new PersonVariables(f.get("age").asInt()),
                    new Coord(f.get("originAtHome").asBoolean() ? 0 : -999, 0), false, false, false, false, false,
                    1, f.get("sex").asInt(), n(f, "income"), f.get("drivingLicense").asInt(), f.get("region").asInt(),
                    n(f, "ownershipRatio"), "A", f.get("hasCar").asBoolean());
            var personPredictor = mock(SwissPersonPredictor.class);
            when(personPredictor.predictVariables(person, trip, List.of())).thenReturn(pv);
            var car = mock(SwissCarPredictor.class);
            var cv = new CarVariables(n(f, "carTime"), n(f, "carCost"), n(f, "distance"), 0);
            when(car.predictVariables(person, trip, List.of())).thenReturn(cv);
            var parking = mock(SwissParkingCostModel.class);
            when(parking.getParkingPrice_CFH(trip, cv)).thenReturn(n(f, "parkingCost"));
            var pt = mock(PtPredictor.class);
            when(pt.predictVariables(person, trip, List.of())).thenReturn(new PtVariables(n(f, "ptInVehicle"),
                    n(f, "ptWaiting"), n(f, "ptAccessEgress"), f.get("transfers").asInt(), n(f, "ptCost"), n(f, "distance")));
            var bike = mock(SwissBikePredictor.class);
            when(bike.predictVariables(person, trip, List.of())).thenReturn(new BikeVariables(n(f, "bikeTime")));
            var walk = mock(WalkPredictor.class);
            when(walk.predictVariables(person, trip, List.of())).thenReturn(new WalkVariables(n(f, "walkTime")));
            var cp = mock(CarPassengerPredictor.class);
            when(cp.predictVariables(person, trip, List.of())).thenReturn(new SwissCarPassengerVariables(
                    n(f, "cpTime"), n(f, "distance"), 0, n(f, "roadDistance")));
            var writer = mock(VariablesWriter.class);
            Map<String, UtilityEstimator> estimators = Map.of(
                    "car", new SwissCarDetailedUtilityEstimator(parameters, car, personPredictor, parking, writer),
                    "pt", new SwissPtDetailedUtilityEstimator(parameters, pt, personPredictor, writer, SwissCostParameters.buildDefault()),
                    "bike", new SwissBikeDetailedUtilityEstimator(parameters, personPredictor, bike, writer),
                    "walk", new SwissWalkDetailedUtilityEstimator(parameters, walk, personPredictor, writer),
                    "car_passenger", new SwissCarPassengerDetailedUtilityEstimator(parameters, cp, personPredictor, writer));
            var passenger = mock(TripCandidate.class); when(passenger.getMode()).thenReturn("car_passenger");
            var walkHistory = mock(TripCandidate.class); when(walkHistory.getMode()).thenReturn("walk");
            List<TripCandidate> previous = !f.get("anyPreviousPassenger").asBoolean() ? List.of(walkHistory)
                    : f.get("previousPassenger").asBoolean() ? List.of(passenger) : List.of(passenger, walkHistory);
            for (var entry : estimators.entrySet()) {
                double expected = sample.get("expected").get(entry.getKey()).asDouble();
                for (double metadata : new double[] {parameters.utilityModelVersion, 1, 3}) {
                    parameters.utilityModelVersion = metadata;
                    double actual = entry.getValue().estimateUtility(person, trip, previous, List.of());
                    assertEquals("Python case " + count + ", mode " + entry.getKey(), expected, actual, 1e-10);
                }
            }
            // Simulation calibration additions remain effective on top of the estimated formulation.
            person.getAttributes().putAttribute("cantonName", "TEST");
            person.getAttributes().putAttribute("carASC", 0.75);
            parameters.swissCanton.car.put("TEST", 1.25);
            parameters.swissCanton.pt.put("TEST", 1.25);
            parameters.swissCanton.bike.put("TEST", 1.25);
            parameters.swissCanton.walk.put("TEST", 1.25);
            parameters.swissCanton.cp.put("TEST", 1.25);
            for (var entry : estimators.entrySet()) {
                double expected = sample.get("expected").get(entry.getKey()).asDouble()
                        + 1.25 + (entry.getKey().equals("car") ? 0.75 : 0.0);
                assertEquals(expected, entry.getValue().estimateUtility(person, trip, previous, List.of()), 1e-10);
            }
            count++;
        }
        assertEquals(32, count);
    }

    @Test public void yamlRoundTripRetainsEveryExportedPythonParameter() throws Exception {
        var fixture = fixture(); var parameters = parameters(fixture);
        var file = temporary.newFile("model.yml");
        parameters.saveToYamlFile(file.toString());
        var restored = SwissCmdpModeParameters.buildDefault();
        ParameterDefinition.applyFile(file, restored);
        restored.validateUtilityModel();
        for (var fields = fixture.get("parameters").fields(); fields.hasNext();) {
            var entry = fields.next(); Object object = restored;
            for (String part : entry.getKey().split("\\.")) object = object.getClass().getField(part).get(object);
            assertEquals(entry.getKey(), entry.getValue().asDouble(), ((Number) object).doubleValue(), 0.0);
        }
        assertEquals(-0.12, restored.cp.betaLongDistance_u_km, 1e-15); // YAML's intentional x3 is not reapplied.
    }

    @Test public void passengerHistoryUsesTheLastCandidateAndSurvivesTheRealEstimatorCache() {
        var config = ConfigUtils.createConfig();
        var scenario = ScenarioUtils.createScenario(config);
        var person = PopulationUtils.getFactory().createPerson(Id.createPersonId("history"));
        var origin = PopulationUtils.createActivityFromCoord("work", new Coord(0, 0));
        var destination = PopulationUtils.createActivityFromCoord("home", new Coord(1000, 0));
        var trip = new DiscreteModeChoiceTrip(origin, destination, "car_passenger", List.of(), 0, 1, 1, new AttributesImpl());
        trip.setDepartureTime(1000);
        var parameters = new SwissCmdpModeParameters();
        parameters.cp.betaPreviousPassenger_u = 1.7;
        parameters.cp.betaAnyPreviousPassenger_u = 0.6;
        var pv = new SwissPersonVariables(new PersonVariables(40), new Coord(0,0), false, false, false, false, false,
                1, 0, 5000.0, 0, 0, 0.0, "A", false);
        var persons = mock(SwissPersonPredictor.class);
        when(persons.predictVariables(eq(person), eq(trip), anyList())).thenReturn(pv);
        var passengers = mock(CarPassengerPredictor.class);
        when(passengers.predictVariables(eq(person), eq(trip), anyList()))
                .thenReturn(new SwissCarPassengerVariables(10, 1, 0, 1.3));
        var cp = new SwissCarPassengerDetailedUtilityEstimator(parameters, passengers, persons, mock(VariablesWriter.class));
        var router = mock(TripRouter.class);
        when(router.calcRoute(eq("car_passenger"), any(), any(), anyDouble(), eq(person), any())).thenAnswer(call -> {
            var leg = PopulationUtils.createLeg("car_passenger"); leg.setTravelTime(600);
            return List.of(leg);
        });
        var estimator = new EqasimUtilityEstimator(router, scenario.getActivityFacilities(), Map.of("car_passenger", cp),
                TimeInterpretation.create(config), List.of(), mock(EpsilonProvider.class), mock(UtilityPenalty.class));
        var cached = new CachedTripEstimator(estimator, List.of("car_passenger"));
        var passenger = mock(TripCandidate.class); when(passenger.getMode()).thenReturn("car_passenger");
        var walk = mock(TripCandidate.class); when(walk.getMode()).thenReturn("walk");
        var first = cached.estimateTrip(person, "car_passenger", trip, List.of());
        var afterPassenger = cached.estimateTrip(person, "car_passenger", trip, List.of(passenger));
        assertEquals(0.0, first.getUtility(), 0.0);
        assertEquals(2.3, afterPassenger.getUtility(), 1e-15);
        var earlierInTour = cached.estimateTrip(person, "car_passenger", trip, List.of(passenger, walk));
        assertEquals(0.6, earlierInTour.getUtility(), 0.0);
        assertSame(afterPassenger, cached.estimateTrip(person, "car_passenger", trip, List.of(walk, passenger)));
        trip.setTourStartIndex(2);
        var firstInNextTour = cached.estimateTrip(person, "car_passenger", trip, List.of(walk, passenger));
        assertEquals(1.7, firstInNextTour.getUtility(), 0.0);
        assertNotSame(afterPassenger, firstInNextTour);
        trip.setTourStartIndex(1);
        assertSame(first, cached.estimateTrip(person, "car_passenger", trip, List.of(passenger, walk)));
        assertSame(earlierInTour, cached.estimateTrip(person, "car_passenger", trip, List.of(walk, passenger, walk)));
        verify(router, times(4)).calcRoute(eq("car_passenger"), any(), any(), anyDouble(), eq(person), any());
    }

    @Test public void validatesProductionScalesWithoutAVersionSwitch() {
        var parameters = SwissCmdpModeParameters.buildDefault();
        parameters.validateUtilityModel();
        // Metadata from old or future YAML files never disables production validation.
        parameters.utilityModelVersion = 1;
        parameters.pt.transferPeak_km = 0;
        assertThrows(IllegalArgumentException.class, parameters::validateUtilityModel);
        parameters.utilityModelVersion = 3;
        assertThrows(IllegalArgumentException.class, parameters::validateUtilityModel);
    }

    @Test public void passengerPredictorUsesRoutedDistanceAndRefreshesForAnotherCandidate() {
        var origin = PopulationUtils.createActivityFromCoord("home", new Coord(0, 0));
        var destination = PopulationUtils.createActivityFromCoord("work", new Coord(1000, 0));
        var trip = new DiscreteModeChoiceTrip(origin, destination, "car", List.of(), 0, 1, 0, new AttributesImpl());
        var person = PopulationUtils.getFactory().createPerson(Id.createPersonId("distance"));
        var predictor = new CarPassengerPredictor(new SwissCmdpModeParameters());
        var first = PopulationUtils.createLeg("car_passenger"); first.setTravelTime(600);
        first.setRoute(org.matsim.core.population.routes.RouteUtils.createGenericRouteImpl(null, null));
        first.getRoute().setDistance(1500);
        var second = PopulationUtils.createLeg("car_passenger"); second.setTravelTime(900);
        second.setRoute(org.matsim.core.population.routes.RouteUtils.createGenericRouteImpl(null, null));
        second.getRoute().setDistance(2500);
        var one = predictor.predictVariables(person, trip, List.of(first));
        var two = predictor.predictVariables(person, trip, List.of(second));
        assertEquals(1.0, one.euclideanDistance_km, 0.0);
        assertEquals(1.5, one.distance_km, 0.0);
        assertEquals(2.5, two.distance_km, 0.0);
        assertEquals(15.0, two.travelTime_min, 0.0);
    }

    @Test public void ptCityEffectsLoadFromParametersAndEnterFullUtility() throws Exception {
        var fixture = fixture();
        var parameters = parameters(fixture);
        Map<String, Object> cityParameters = Map.of(
                "pt.betaDestinationZurich_u", 0.11, "pt.betaDestinationGeneva_u", 0.22,
                "pt.betaDestinationBasel_u", 0.33, "pt.betaDestinationLausanne_u", 0.44,
                "pt.betaDestinationLuzern_u", 0.55, "pt.betaDestinationBern_u", 0.66);
        ParameterDefinition.applyMap(parameters, cityParameters);
        var factory = PopulationUtils.getFactory();
        var person = factory.createPerson(Id.createPersonId("pt-cities"));
        var origin = factory.createActivityFromCoord("home", new Coord(0, 0));
        var destination = factory.createActivityFromCoord("work", new Coord(7000, 0));
        destination.getAttributes().putAttribute("municipalityType", "urban");
        for (String density : List.of("employeeDensity", "companiesDensity", "populationDensity"))
            destination.getAttributes().putAttribute(density, 0.0);
        var trip = new DiscreteModeChoiceTrip(origin, destination, "pt", List.of(), 0, 1, 0, new AttributesImpl());
        var persons = mock(SwissPersonPredictor.class);
        var pv = new SwissPersonVariables(new PersonVariables(40), new Coord(0, 0),
                false, false, false, false, false, 1, 0, 5000.0, 1, 0, 0.0, "A", true);
        when(persons.predictVariables(person, trip, List.of())).thenReturn(pv);
        var predictor = mock(PtPredictor.class);
        when(predictor.predictVariables(person, trip, List.of()))
                .thenReturn(new PtVariables(20.0, 5.0, 10.0, 1, 3.0, 7.0));
        var estimator = new SwissPtDetailedUtilityEstimator(parameters, predictor, persons,
                mock(VariablesWriter.class), SwissCostParameters.buildDefault());
        double baseline = estimator.estimateUtility(person, trip, List.of());
        assertEquals(0.0, estimator.estimateBigCitiesUtility(trip), 0.0);
        int[] municipalities = {261, 6621, 2701, 5586, 1061, 351};
        double[] coefficients = {0.11, 0.22, 0.33, 0.44, 0.55, 0.66};
        for (int i = 0; i < municipalities.length; i++) {
            for (Object municipality : List.of(municipalities[i], String.valueOf(municipalities[i]))) {
                destination.getAttributes().putAttribute("municipalityId", municipality);
                assertEquals(coefficients[i], estimator.estimateBigCitiesUtility(trip), 1e-12);
                assertEquals(baseline + coefficients[i], estimator.estimateUtility(person, trip, List.of()), 1e-12);
            }
        }
        destination.getAttributes().putAttribute("municipalityId", "9999");
        assertEquals(baseline, estimator.estimateUtility(person, trip, List.of()), 1e-12);
    }

    private static double n(JsonNode node, String key) { return node.get(key).asDouble(); }
    private static JsonNode fixture() throws Exception {
        try (var input = TestCurrentUtilityModel.class.getResourceAsStream(FIXTURE)) {
            assertNotNull(input); return new ObjectMapper().readTree(input);
        }
    }
    private static SwissCmdpModeParameters parameters(JsonNode fixture) {
        var parameters = SwissCmdpModeParameters.buildDefault();
        Map<String, Object> values = new ObjectMapper().convertValue(fixture.get("parameters"), new TypeReference<>() { });
        values.remove("utilityModelVersion");
        ParameterDefinition.applyMap(parameters, values);
        parameters.validateUtilityModel();
        return parameters;
    }
}
