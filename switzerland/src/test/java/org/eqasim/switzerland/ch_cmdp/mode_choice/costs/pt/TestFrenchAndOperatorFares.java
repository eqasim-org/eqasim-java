package org.eqasim.switzerland.ch_cmdp.mode_choice.costs.pt;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import java.net.URL;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.eqasim.core.simulation.mode_choice.utilities.variables.PersonVariables;
import org.eqasim.switzerland.ch_cmdp.mode_choice.costs.pt.inputs.Authority;
import org.eqasim.switzerland.ch_cmdp.mode_choice.costs.pt.inputs.NetworkOfDistances;
import org.eqasim.switzerland.ch_cmdp.mode_choice.costs.pt.inputs.PtRoutes;
import org.eqasim.switzerland.ch_cmdp.mode_choice.costs.pt.inputs.SwissPtPricingInputs;
import org.eqasim.switzerland.ch_cmdp.mode_choice.costs.pt.inputs.ZonalRegistry;
import org.eqasim.switzerland.ch_cmdp.mode_choice.costs.pt.inputs.Zone;
import org.eqasim.switzerland.ch_cmdp.mode_choice.utilities.predictors.StopPlaces;
import org.eqasim.switzerland.ch_cmdp.mode_choice.utilities.predictors.SwissPtRoutePredictor;
import org.eqasim.switzerland.ch_cmdp.mode_choice.utilities.variables.SwissPtLegVariables;
import org.junit.BeforeClass;
import org.junit.Test;
import org.matsim.api.core.v01.Coord;
import org.matsim.api.core.v01.Id;
import org.matsim.core.config.Config;
import org.matsim.core.config.ConfigUtils;
import org.matsim.core.scenario.ScenarioUtils;
import org.matsim.pt.transitSchedule.api.TransitSchedule;
import org.matsim.pt.transitSchedule.api.TransitScheduleFactory;
import org.matsim.pt.transitSchedule.api.TransitStopFacility;

/**
 * The fares of eqasim-switzerland that the zone networks do not cover: by operator (operatorFare, a tariff factor on
 * the SBB tariff), by distance (distanceFare: the TER and the cars Région Express in France), by origin and destination
 * (odFares: the cars Région Haute-Savoie), the line subscriptions of the French residents, and the zones valid for
 * subscriptions only.
 *
 * The inputs are in the test resources (pt_pricing_french). The expected prices are those of the Python model
 * (utils/gtfs_router/pricing.py: tariff_price, default_price, DistanceFare.price) on the same pricing description.
 */
public class TestFrenchAndOperatorFares {
    private static final String FOLDER = "/org/eqasim/switzerland/ch_cmdp/pt_pricing_french/";
    private static final Authority SBB = new Authority("SBB", 0, "SBB");
    private static final double[] IN_FRANCE = { 6.24, 46.19 };

    private static SwissPtStageCostCalculator calculator;
    private static PtRoutes routes;

    @BeforeClass
    public static void read() throws Exception {
        URL context = TestFrenchAndOperatorFares.class.getResource(FOLDER + "pricingDescription.xml");
        Config config = ConfigUtils.createConfig(context);
        SwissPtPricingConfigGroup group = SwissPtPricingConfigGroup.getOrCreate(config);
        group.setPricingDescriptionPath("pricingDescription.xml");
        group.setOdStopsPath("od_stops.csv");
        group.setOdFaresPath("od_fares.csv");
        group.setPtRoutesPath("pt_routes.csv");
        calculator = SwissPtPricingInputs.readCalculator(config, group);
        routes = SwissPtPricingInputs.readRoutes(config, group);
    }

    /** A leg of a route over some stops (in France unless swiss), of km, with the zones given (none: no network). */
    private static SwissPtLegVariables leg(String routeId, double km, boolean swiss, Map<String, List<Zone>> zones,
            double sbbKm, String... stops) {
        List<String> ids = Arrays.asList(stops);
        List<Collection<Zone>> stopZones = new ArrayList<>();
        double[] distances = new double[stops.length];
        double[][] lonLat = new double[stops.length][];
        for (int i = 0; i < stops.length; i++) {
            stopZones.add(List.of());
            distances[i] = i == stops.length - 1 ? km * 1000.0 : 0.0;
            lonLat[i] = IN_FRANCE;
        }
        SwissPtLegVariables leg = new SwissPtLegVariables(zones, 0, 600, km * 1000.0, sbbKm, stops[0],
                stops[stops.length - 1], stops[0], stops[stops.length - 1], ids, stopZones, distances);
        leg.locate(id -> swiss);
        leg.routeId = routeId;
        leg.route = routes.get(routeId);
        leg.stopLonLat = lonLat;
        return leg;
    }

    private static SwissPtLegVariables leg(String routeId, double km, String... stops) {
        return leg(routeId, km, false, Map.of(), -1, stops);
    }

    private static double price(int age, SwissPtLegVariables... legs) {
        return calculator.price(List.of(legs), false, new PersonVariables(age));
    }

    @Test
    public void readsTheFareElementsAndTheirTables() {
        assertEquals(6, routes.size());
        assertEquals("Rhätische Bahn", routes.get("RHB19").agency());
        assertNotNull(calculator.getDistanceFares());
        assertEquals(List.of("CarsRegionExpress", "TER"),
                calculator.getDistanceFares().fares().stream().map(DistanceFares.DistanceFare::name).toList());
        assertNotNull(calculator.getOdFares());
        assertEquals("Y02", calculator.getOdFares().lineOf("Y02b"));
    }

    @Test
    public void operatorWithTariffFactorIsPricedOnTheSbbTariff() {
        // the first operatorFare that matches: the Bernina line (1.9), else the RhB (1.3)
        DefaultDistanceBasedCalculator distance = (DefaultDistanceBasedCalculator) calculator.calculator("None");
        assertEquals(1.9, distance.tariffFactor(leg("RHB19", 10, "A", "B")), 1e-9);
        assertEquals(1.3, distance.tariffFactor(leg("RHB1", 10, "A", "B")), 1e-9);
        assertNull(distance.tariffFactor(leg("TER1", 10, "A", "B")));

        // 10 km × 1.9 = 19 tariff km on the SBB tariff (Python: tariff_price(19) = 9.20, 4.60 with the half fare)
        SwissPtLegVariables bernina = leg("RHB19", 10, true, Map.of(), -1, "A", "B");
        assertEquals(9.20, price(30, bernina), 1e-9);
        assertEquals(4.60, calculator.price(List.of(bernina), true, new PersonVariables(30)), 1e-9);

        // with an SBB leg of 30 km: one ticket of 49 tariff km (Python: 20.80)
        SwissPtLegVariables sbb = leg(null, 30, true, Map.of("SBB", List.of(new Zone(SBB, "SBB", List.of()))), 30.0, "C", "A");
        assertEquals(20.80, price(30, sbb, bernina), 1e-9);
    }

    @Test
    public void terAndCoachesInFranceArePricedByDistance() {
        // TER: 0.819 + 0.2415 km - 0.00039 km², 40 km (Python: 9.85), half for a child of 10 (4.93), at most 200 km
        assertEquals(9.85, price(30, leg("TER1", 40, "TA", "TB")), 1e-9);
        assertEquals(4.93, price(10, leg("TER1", 40, "TA", "TB")), 1e-9);
        assertEquals(33.52, price(30, leg("TER1", 250, "TA", "TB")), 1e-9);

        // a coach X51 then a TER train: one ticket, by the fare of the train, on 60 km (Python: 13.91)
        assertEquals(13.91, price(30, leg("X1", 20, "XA", "TA"), leg("TER1", 40, "TA", "TB")), 1e-9);

        // a leg with a stop in Switzerland has the Swiss fares, not the TER fare
        assertNull(calculator.getDistanceFares().fare(leg("TER1", 40, true, Map.of(), -1, "TA", "TB")));
    }

    @Test
    public void coachLinesArePricedByOriginAndDestination() {
        assertEquals(1.60, price(30, leg("Y02a", 10, "TAN1", "MID1")), 1e-9);
        assertEquals(0.75, price(8, leg("Y02a", 10, "TAN1", "MID1")), 1e-9);

        // two legs on the line one after the other: one ticket Taninges - Annemasse (zone2, no child price)
        assertEquals(3.20, price(30, leg("Y02a", 10, "TAN1", "MID1"), leg("Y02b", 10, "MID2", "ANN2")), 1e-9);
        assertEquals(3.20, price(8, leg("Y02a", 10, "TAN1", "MID1"), leg("Y02b", 10, "MID2", "ANN2")), 1e-9);

        // a stop without a label: priced as usual (by distance, 12 km: Python 8.80)
        assertEquals(8.80, price(30, leg("Y02a", 12, "TAN1", "NOWHERE")), 1e-9);
    }

    @Test
    public void lineSubscriptionsCoverTheirLegs() {
        // the platforms of a station are one place (the smallest stop id), the stops of another name are not
        Config config = ConfigUtils.createConfig();
        config.global().setCoordinateSystem("EPSG:2056");
        TransitSchedule schedule = ScenarioUtils.createScenario(config).getTransitSchedule();
        TransitScheduleFactory factory = schedule.getFactory();
        addStop(schedule, factory, "TER-A", "Annemasse", 2_500_000, 1_115_000);
        addStop(schedule, factory, "TER-A2.link:7", "Annemasse", 2_500_100, 1_115_050);
        addStop(schedule, factory, "TER-B", "Reignier", 2_505_000, 1_108_000);
        addStop(schedule, factory, "BUS-A", "Annemasse", 2_503_000, 1_115_000);

        SwissPtRoutePredictor predictor = new SwissPtRoutePredictor(schedule, new ZonalRegistry(List.of(), List.of()),
                new NetworkOfDistances(), routes, "EPSG:2056");
        assertEquals("TER-A", predictor.place("TER-A2"));
        assertEquals("BUS-A", predictor.place("BUS-A"));
        assertEquals("Annemasse", StopPlaces.nameKey("  Annemasse "));

        LineSubscription lines = LineSubscription.parse("TER:TER-A|TER-B;Y02:TANINGES|MIDDLE");
        SwissPtLegVariables ter = leg("TER1", 10, "TER-A2", "TER-B");
        SwissPtLegVariables coach = leg("Y02a", 10, "TAN1", "MID1");
        SwissPtLegVariables beyond = leg("Y02a", 10, "TAN1", "ANN1");
        assertTrue(calculator.lineCovers(ter, lines, predictor::place));
        assertTrue(calculator.lineCovers(coach, lines, predictor::place));
        assertFalse(calculator.lineCovers(beyond, lines, predictor::place));
        assertTrue(calculator.lineCovers(beyond, LineSubscription.parse("Y02:*"), predictor::place));

        List<SwissPtLegVariables> legs = List.of(ter, beyond);
        List<SwissPtLegVariables> paid = SwissPtTripCost.withLineSubscription(legs, legs, lines, predictor, calculator);
        assertNull(paid.get(0));
        assertNotNull(paid.get(1));
        assertEquals(3.20, calculator.price(legs, paid, false, new PersonVariables(30)), 1e-9);
    }

    @Test
    public void lineSubscriptionsAreParsed() {
        LineSubscription lines = LineSubscription.parse(" TER:87745000|87745497 ; Y81:* ;");
        assertEquals("TER:87745000|87745497;Y81:*", lines.toString());
        assertTrue(lines.covers("Y81", "x", "y"));
        assertFalse(lines.covers("TER", "87745000", "x"));
        assertTrue(LineSubscription.parse("").isEmpty());
    }

    @Test
    public void zonesValidForSubscriptionsOnlySellNoSingleTicket() {
        Authority libero = new Authority("Libero", 2, "Verbund");
        Map<String, List<Zone>> oberland = new LinkedHashMap<>();
        oberland.put("Libero", List.of(new Zone(libero, "100", List.of()), new Zone(libero, "800", List.of())));
        oberland.put("SBB", List.of(new Zone(SBB, "SBB", List.of())));
        assertEquals(List.of("SBB"), List.copyOf(SwissPtRoutePredictor.singleTicketZones(oberland).keySet()));

        Map<String, List<Zone>> bern = Map.of("Libero", List.of(new Zone(libero, "100", List.of())));
        assertEquals(bern, SwissPtRoutePredictor.singleTicketZones(bern));
    }

    private static void addStop(TransitSchedule schedule, TransitScheduleFactory factory, String id, String name, double x,
            double y) {
        TransitStopFacility stop = factory.createTransitStopFacility(Id.create(id, TransitStopFacility.class),
                new Coord(x, y), false);
        stop.setName(name);
        schedule.addStopFacility(stop);
    }
}
