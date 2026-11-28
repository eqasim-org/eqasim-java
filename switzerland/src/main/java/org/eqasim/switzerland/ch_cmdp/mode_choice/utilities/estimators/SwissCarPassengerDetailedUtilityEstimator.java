package org.eqasim.switzerland.ch_cmdp.mode_choice.utilities.estimators;

import com.google.inject.Inject;
import org.eqasim.core.components.calibration.VariablesWriter;
import org.eqasim.switzerland.ch_cmdp.calibration.CmdpCalibrationVariables;
import org.eqasim.core.simulation.mode_choice.utilities.UtilityEstimator;
import org.eqasim.core.simulation.mode_choice.utilities.predictors.PredictorUtils;
import org.eqasim.switzerland.ch_cmdp.mode_choice.parameters.SwissCmdpModeParameters;
import org.eqasim.switzerland.ch_cmdp.mode_choice.utilities.predictors.CarPassengerPredictor;
import org.eqasim.switzerland.ch_cmdp.mode_choice.utilities.predictors.SwissPersonPredictor;
import org.eqasim.switzerland.ch_cmdp.mode_choice.utilities.variables.SwissCarPassengerVariables;
import org.eqasim.switzerland.ch_cmdp.mode_choice.utilities.variables.SwissPersonVariables;
import org.matsim.api.core.v01.population.Person;
import org.matsim.api.core.v01.population.PlanElement;
import org.matsim.contribs.discrete_mode_choice.model.DiscreteModeChoiceTrip;
import org.matsim.contribs.discrete_mode_choice.model.trip_based.candidates.TripCandidate;

import java.util.HashMap;
import java.util.List;
import java.util.Map;


public class SwissCarPassengerDetailedUtilityEstimator implements UtilityEstimator {
    private final SwissCmdpModeParameters parameters;
    private final SwissPersonPredictor personPredictor;
    private final CarPassengerPredictor carPredictor;
    private final VariablesWriter variablesWriter;

    @Inject
    public SwissCarPassengerDetailedUtilityEstimator(SwissCmdpModeParameters parameters, CarPassengerPredictor carPredictor,
                                                     SwissPersonPredictor personPredictor, VariablesWriter variablesWriter) {
        this.personPredictor = personPredictor;
        this.parameters = parameters;
        this.carPredictor = carPredictor;
        this.variablesWriter = variablesWriter;
    }

    protected double estimateRegionalUtility(SwissPersonVariables personVariables) {
        if (personVariables.cantonCluster == 1) {
            return parameters.cp.betaRegion1_u;
        } else if (personVariables.cantonCluster == 2) {
            return parameters.cp.betaRegion2_u;
        } else {
            return 0.0;
        }
    }

    protected double estimateConstantUtility() {
        return parameters.cp.alpha_u;
    }

    protected double estimateTravelTimeUtility(DiscreteModeChoiceTrip trip, SwissCarPassengerVariables variables) {
        double tt = variables.travelTime_min / parameters.timeScale_min;
        return parameters.cp.betaTravelTime_u_min * Math.pow(tt, parameters.cp.travelTimeExponent);
    }

    protected double estimateUrbanDestinationUtility(DiscreteModeChoiceTrip trip) {
        return Utils.destinationIsUrban(trip) ? parameters.cp.betaUrbanDestination_u : 0.0;
    }

    protected double estimateAgeUtility(SwissPersonVariables personVariables) {
        if (parameters.isCurrentUtilityModel()) {
            return Utils.ageCurve(personVariables.age_a, parameters.cp.betaAgeLinear_u,
                    parameters.cp.betaAgeCurvature_u);
        }
        return parameters.cp.betaAge_u * Math.max(0.0, personVariables.age_a - 17) / parameters.ageScale_year;
    }

    protected double estimateIncomeUtility(SwissPersonVariables personVariables) {
        if (!parameters.isCurrentUtilityModel()) return 0.0;
        return Utils.incomeCurve(personVariables.income, parameters.incomeCurveReference_CHF,
                parameters.cp.betaIncomeLinear_u, parameters.cp.betaIncomeCurvature_u);
    }

    protected double estimateSexUtility(SwissPersonVariables personVariables) {
        return personVariables.sex==1 ? parameters.cp.betaSex_u :0.0;
    }

    protected double estimateHomeOriginUtility(DiscreteModeChoiceTrip trip) {
        return Utils.originIsHome(trip) ? parameters.cp.betaOriginHome_u : 0.0;
    }

    protected double estimateWorkDestinationUtility(DiscreteModeChoiceTrip trip) {
        return Utils.destinationIsWork(trip) ? parameters.cp.betaDestinationWork_u : 0.0;
    }

    protected double estimateHomeDestinationUtility(DiscreteModeChoiceTrip trip) {
        return Utils.destinationIsHome(trip) ? parameters.cp.betaDestinationHome_u : 0.0;
    }

    protected double estimateEducationDestinationUtility(DiscreteModeChoiceTrip trip) {
        return Utils.destinationIsEducation(trip) ? parameters.cp.betaDestinationEducation_u : 0.0;
    }

    protected double estimateShoppingDestinationUtility(DiscreteModeChoiceTrip trip) {
        return Utils.destinationIsShopping(trip) ? parameters.cp.betaDestinationShopping_u : 0.0;
    }

    protected double estimateLeisureDestinationUtility(DiscreteModeChoiceTrip trip) {
        return Utils.destinationIsLeisure(trip) ? parameters.cp.betaDestinationLeisure_u : 0.0;
    }

    protected double estimateOtherDestinationUtility(DiscreteModeChoiceTrip trip) {
        return Utils.destinationIsOther(trip) ? parameters.cp.betaDestinationOther_u : 0.0;
    }

    protected double estimateUrbancoreDestinationUtility(DiscreteModeChoiceTrip trip) {
        return Utils.destinationIsUrbanCore(trip) ? parameters.cp.betaUrbancoreDestination_u : 0.0;
    }

    protected double estimateRetiredUtility(SwissPersonVariables personVariables) {
        if (parameters.isCurrentUtilityModel()) return 0.0;
        return Utils.isRetired(personVariables) ? parameters.cp.betaRetired_u : 0.0;
    }

    protected double estimateJuniorUtility(SwissPersonVariables personVariables) {
        if (parameters.isCurrentUtilityModel()) return 0.0;
        return Utils.isJunior(personVariables) ? parameters.cp.betaJunior_u : 0.0;
    }

    protected double estimateLowIncomeUtility(SwissPersonVariables personVariables) {
        if (parameters.isCurrentUtilityModel()) return 0.0;
        return Utils.isLowIncome(personVariables, parameters) ? parameters.cp.betaLowIncome_u : 0.0;
    }

    protected double estimateHighIncomeUtility(SwissPersonVariables personVariables) {
        if (parameters.isCurrentUtilityModel()) return 0.0;
        return Utils.isHighIncome(personVariables, parameters) ? parameters.cp.betaHighIncome_u : 0.0;
    }

    protected double estimateDrivingLicenseUtility(SwissPersonVariables personVariables) {
        return personVariables.drivingLicense==1 ? parameters.cp.betaDrivingLicense_u :0.0;
    }

    protected double estimateShortDistanceUtility(DiscreteModeChoiceTrip trip) {
        if (parameters.isCurrentUtilityModel()) {
            return parameters.cp.betaShortDistance_u * Utils.shortDistanceCurve(trip,
                    parameters.cp.shortDistanceExponent);
        }
        return Utils.isShortDistanceTrip(trip, parameters)? parameters.cp.betaShortDistance_u :0.0;
    }

    protected double estimateLongDistanceUtility(DiscreteModeChoiceTrip trip) {
        if (parameters.isCurrentUtilityModel()) return 0.0;
        return Utils.isLongDistanceTrip(trip, parameters)? parameters.cp.betaLongDistance_u :0.0;
    }

    protected double estimateVeryLongDistanceUtility(DiscreteModeChoiceTrip trip) {
        if (parameters.isCurrentUtilityModel()) return 0.0;
        return Utils.isVeryLongDistanceTrip(trip, parameters)? parameters.cp.betaVeryLongDistance_u :0.0;
    }

    protected double estimateDistanceUtility(DiscreteModeChoiceTrip trip) {
        double distance_km = PredictorUtils.calculateEuclideanDistance_km(trip);
        return parameters.cp.betaDistance_u_km * Math.max(distance_km-30.0,0.0) / parameters.distanceScale_km ;
    }

    protected double estimateDistanceUtility(DiscreteModeChoiceTrip trip, SwissCarPassengerVariables variables) {
        if (!parameters.isCurrentUtilityModel()) return estimateDistanceUtility(trip);
        // The YAML coefficient already includes the intentional Python export-time long-distance multiplier.
        return parameters.cp.betaDistance_u_km * variables.distance_km / parameters.distanceScale_km
                + parameters.cp.betaLongDistance_u_km * Math.max(
                        variables.distance_km - parameters.cp.longDistanceThreshold_km, 0.0);
    }

    protected double estimateWorkOriginUtility(DiscreteModeChoiceTrip trip) {
        return parameters.isCurrentUtilityModel() && Utils.originIsWork(trip) ? parameters.cp.betaOriginWork_u : 0.0;
    }

    /** Bit zero: previous trip; bit one: any previous passenger trip within the current tour. */
    @Override
    public long getCacheContext(Person person, DiscreteModeChoiceTrip trip, List<TripCandidate> previousTrips) {
        if (!parameters.isCurrentUtilityModel() || previousTrips.isEmpty()) return 0L;
        long history = "car_passenger".equals(previousTrips.getLast().getMode()) ? 1L : 0L;
        for (int i = previousTrips.size() - 1; i >= trip.getTourStartIndex(); i--) {
            if ("car_passenger".equals(previousTrips.get(i).getMode())) return history | 2L;
        }
        return history;
    }

    protected double estimateCarOwnershipUtility(SwissPersonVariables personVariables) {
        return personVariables.carOwnershipRatio * parameters.cp.betaCarOwnershipRatio_u;
    }

    protected double estimateHasCarUtility(SwissPersonVariables personVariables) {
        return personVariables.hasCar? parameters.cp.betaHasCar_u:0.0;
    }

    protected double estimateDensitiesUtility(DiscreteModeChoiceTrip trip) {
        double aggregatedDensities = Utils.getDensitiesAtDestination(trip, parameters);
        return parameters.cp.betaDensities_u * aggregatedDensities;
    }

    protected double estimateCantonUtility(Person person) {
        Object cantonObj = person.getAttributes().getAttribute("cantonName");
        if (cantonObj instanceof String canton) {
            return parameters.swissCanton.cp.getOrDefault(canton, 0.0);
        }
        return 0.0;
    }

    @Override
    public double estimateUtility(Person person, DiscreteModeChoiceTrip trip, List<? extends PlanElement> elements) {
        return estimateUtility(person, trip, List.of(), elements);
    }

    @Override
    public double estimateUtility(Person person, DiscreteModeChoiceTrip trip, List<TripCandidate> previousTrips,
                                  List<? extends PlanElement> elements) {
        SwissPersonVariables personVariables = personPredictor.predictVariables(person, trip, elements);
        SwissCarPassengerVariables variables = carPredictor.predictVariables(person, trip, elements);

        double utility = 0.0;
        utility += estimateConstantUtility();
        utility += estimateTravelTimeUtility(trip, variables);
        // person attributes
        utility += estimateAgeUtility(personVariables);
        utility += estimateIncomeUtility(personVariables);
        utility += estimateSexUtility(personVariables);
        utility += estimateRetiredUtility(personVariables);
        utility += estimateJuniorUtility(personVariables);
        utility += estimateLowIncomeUtility(personVariables);
        utility += estimateHighIncomeUtility(personVariables);
        utility += estimateDrivingLicenseUtility(personVariables);
        // purposes
        utility += estimateHomeDestinationUtility(trip);
        utility += estimateWorkDestinationUtility(trip);
        utility += estimateEducationDestinationUtility(trip);
        utility += estimateShoppingDestinationUtility(trip);
        utility += estimateLeisureDestinationUtility(trip);
        utility += estimateOtherDestinationUtility(trip);
        // origin
        utility += estimateHomeOriginUtility(trip);
        utility += estimateWorkOriginUtility(trip);
        // destination
        utility += estimateDensitiesUtility(trip);
        // region
        utility += estimateRegionalUtility(personVariables);
        // distance
        utility += estimateShortDistanceUtility(trip);
        utility += estimateLongDistanceUtility(trip);
        utility += estimateVeryLongDistanceUtility(trip);
        utility += estimateDistanceUtility(trip, variables);
        long history = getCacheContext(person, trip, previousTrips);
        long previousPassenger = history & 1L;
        long anyPreviousPassenger = (history >>> 1) & 1L;
        utility += parameters.cp.betaPreviousPassenger_u * previousPassenger;
        utility += parameters.cp.betaAnyPreviousPassenger_u * anyPreviousPassenger;
        // location
        utility += estimateUrbanDestinationUtility(trip);
        utility += estimateUrbancoreDestinationUtility(trip);
        // canton
        utility += estimateCantonUtility(person);
        // car ownership
        utility += estimateCarOwnershipUtility(personVariables);
        utility += estimateHasCarUtility(personVariables);

        if(variablesWriter.isInitiated()) {
            writeVariablesToCsv(person, trip, variables, personVariables, utility, previousPassenger, anyPreviousPassenger);
        }

        return utility;
    }

    private void writeVariablesToCsv(Person person, DiscreteModeChoiceTrip trip, SwissCarPassengerVariables cpVariables,
                                     SwissPersonVariables personVariables, double utility,
                                     long previousPassenger, long anyPreviousPassenger) {
        Map<String, String> attributes = new HashMap<>();
        CmdpCalibrationVariables.addCommon(attributes, person, trip, personVariables, parameters,
                cpVariables.euclideanDistance_km);
        attributes.put("drivingLicense", String.valueOf(personVariables.drivingLicense));
        attributes.put("veryLongDistance", Utils.isVeryLongDistanceTrip(trip, parameters) ? "1" : "0");
        attributes.put("hasCar", personVariables.hasCar ? "1" : "0");
        attributes.put("travelTime_min", String.valueOf(cpVariables.travelTime_min));
        attributes.put("distance_km", String.valueOf(cpVariables.distance_km));
        attributes.put("previousPassenger", String.valueOf(previousPassenger));
        attributes.put("anyPreviousPassenger", String.valueOf(anyPreviousPassenger));
        variablesWriter.writeVariables("car_passenger", person.getId().toString(), trip.getIndex(),
                trip.getDepartureTime(), utility, attributes);
    }
}
