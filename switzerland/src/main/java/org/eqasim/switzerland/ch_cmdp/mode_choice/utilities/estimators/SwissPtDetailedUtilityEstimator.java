package org.eqasim.switzerland.ch_cmdp.mode_choice.utilities.estimators;

import com.google.inject.Inject;
import org.eqasim.core.components.calibration.VariablesWriter;
import org.eqasim.switzerland.ch_cmdp.calibration.CmdpCalibrationVariables;
import org.eqasim.core.simulation.mode_choice.utilities.estimators.PtUtilityEstimator;
import org.eqasim.core.simulation.mode_choice.utilities.predictors.PtPredictor;
import org.eqasim.core.simulation.mode_choice.utilities.variables.PtVariables;
import org.eqasim.switzerland.ch_cmdp.mode_choice.parameters.SwissCmdpModeParameters;
import org.eqasim.switzerland.ch_cmdp.mode_choice.parameters.SwissCostParameters;
import org.eqasim.switzerland.ch_cmdp.mode_choice.utilities.predictors.SwissPersonPredictor;
import org.eqasim.switzerland.ch_cmdp.mode_choice.utilities.variables.SwissPersonVariables;
import org.matsim.api.core.v01.population.Person;
import org.matsim.api.core.v01.population.PlanElement;
import org.matsim.contribs.discrete_mode_choice.model.DiscreteModeChoiceTrip;

import java.util.HashMap;
import java.util.List;
import java.util.Map;


public class SwissPtDetailedUtilityEstimator extends PtUtilityEstimator {
    private final SwissCmdpModeParameters parameters;
    private final PtPredictor ptPredictor;
    private final SwissPersonPredictor personPredictor;
    private final VariablesWriter variablesWriter;
    private final boolean correctPtVariables = false;
    private final SwissCostParameters swissCostParameters;

    @Inject
    public SwissPtDetailedUtilityEstimator(SwissCmdpModeParameters parameters, PtPredictor predictor,
                                           SwissPersonPredictor personPredictor,
                                           VariablesWriter variablesWriter,
                                           SwissCostParameters swissCostParameters) {
        super(parameters, predictor);
        this.ptPredictor  = predictor;
        this.parameters = parameters;
        this.personPredictor = personPredictor;
        this.variablesWriter = variablesWriter;
        this.swissCostParameters = swissCostParameters;
    }

    protected double estimateRegionalUtility(SwissPersonVariables personVariables) {
        if (personVariables.cantonCluster == 1) {
            return parameters.pt.betaRegion1_u;
        } else if (personVariables.cantonCluster == 2) {
            return parameters.pt.betaRegion2_u;
        } else {
            return 0.0;
        }
    }

    protected double estimateConstantUtility() {
        return parameters.pt.alpha_u;
    }

    private double acessEgressTime(PtVariables variables) {
        double accessEgressTime = variables.accessEgressTime_min;
        if (correctPtVariables) {
            accessEgressTime = Math.max(
                    0.5,
                    3.74139006e+01 * Math.pow(accessEgressTime, 0.5) - 5.62447737 * accessEgressTime
                    + 2.74407303e-02 * Math.pow(accessEgressTime, 2) - 5.05288057e+01
            );
        }
        return accessEgressTime;
    }

    private double inVehicleTime(PtVariables variables) {
        double inVehicleTime = variables.inVehicleTime_min;
        if (correctPtVariables) {
            inVehicleTime = Math.max(0.5,
                    1.25090972 * Math.pow(inVehicleTime, 0.9551884) - 0.64645406
            );
        }
        return inVehicleTime;
    }

    private double waitingTime(PtVariables variables) {
        double waitingTime = variables.waitingTime_min;
        if (correctPtVariables) {
            waitingTime = Math.max(0.0,
                    6.788727 * Math.pow(waitingTime, 0.25804366) + 0.23722529
            );
        }
        return waitingTime;
    }

    private double lineSwitches(PtVariables variables) {
        double lineSwitches = variables.numberOfLineSwitches;
        if (correctPtVariables) {
            lineSwitches = Math.max(0.0,
                    1.49791876 * Math.pow(lineSwitches, 0.1978368) + 0.05493884
            );
        }
        return lineSwitches;
    }

    protected double estimateAccessEgressTimeUtility(PtVariables variables) {
        double accessEgressTime = acessEgressTime(variables);
        accessEgressTime = accessEgressTime / parameters.timeScale_min;
        return parameters.pt.betaAccessEgressTime_u_min * Math.pow(accessEgressTime, parameters.pt.accessEgressTimeExponent);
    }

    protected double estimateInVehicleTimeUtility(PtVariables variables) {
        double inVehicleTime = inVehicleTime(variables);
        inVehicleTime = inVehicleTime / parameters.timeScale_min;
        return parameters.pt.betaInVehicleTime_u_min * Math.pow(inVehicleTime, parameters.pt.inVehicleTimeExponent);
    }

    protected double estimateWaitingTimeUtility(PtVariables variables) {
        if (parameters.isCurrentUtilityModel()) {
            return parameters.pt.betaWaitingTime_u_min * Math.max(variables.waitingTime_min, 0.0) / parameters.timeScale_min;
        }
        double waitingTime = waitingTime(variables);
        waitingTime = waitingTime / parameters.timeScale_min;
        return parameters.pt.betaWaitingTime_u_min * Math.pow(waitingTime, parameters.pt.waitingTimeExponent);
    }

    protected double estimateLineSwitchUtility(PtVariables variables) {
        if (parameters.isCurrentUtilityModel()) {
            double count = Math.max(variables.numberOfLineSwitches, 0.0);
            double power = parameters.pt.transferCountPower;
            double transformed = Math.expm1(power * Math.log1p(count)) / Math.expm1(power * Math.log(2.0));
            double distance = Math.max(variables.euclideanDistance_km, 0.0) / parameters.pt.transferPeak_km;
            double distanceEffect = Utils.positivePower(distance * Math.exp(1.0 - distance), parameters.pt.transferShape);
            return parameters.pt.betaLineSwitch_u * transformed * (1.0 + parameters.pt.transferAmplitude * distanceEffect);
        }
        double lineSwitches = lineSwitches(variables);
        return parameters.pt.betaLineSwitch_u * Math.pow(lineSwitches, parameters.pt.lineSwitchExponent);
    }

    protected double estimateMonetaryCostUtility(PtVariables variables, SwissPersonVariables personVariables) {
        double distance = Math.max(swissCostParameters.ptRegionalRadius_km-variables.euclideanDistance_km, 0.0) / parameters.distanceScale_km ;
        double costCorrection = parameters.pt.betaDistance_u_km * Math.pow(distance, parameters.pt.distanceExponent);
        double cost = variables.cost_MU + (parameters.isCurrentUtilityModel() ? 0.0 : costCorrection);
        double interaction = Utils.interaction(variables.euclideanDistance_km, personVariables.income, parameters);

        return parameters.betaCost_u_MU * interaction * cost;
    }

    protected double estimateAgeUtility(SwissPersonVariables personVariables) {
        if (parameters.isCurrentUtilityModel()) {
            return Utils.ageCurve(personVariables.age_a, parameters.pt.betaAgeLinear_u,
                    parameters.pt.betaAgeCurvature_u);
        }
        return parameters.pt.betaAge_u * Math.max(0.0, personVariables.age_a - 17) / parameters.ageScale_year;
    }

    protected double estimateIncomeUtility(SwissPersonVariables personVariables) {
        if (!parameters.isCurrentUtilityModel()) return 0.0;
        return Utils.incomeCurve(personVariables.income, parameters.incomeCurveReference_CHF,
                parameters.pt.betaIncomeLinear_u, parameters.pt.betaIncomeCurvature_u);
    }

    protected double estimateSexUtility(SwissPersonVariables personVariables) {
        return personVariables.sex==1 ? parameters.pt.betaSex_u :0.0;
    }

    protected double estimateHomeOriginUtility(DiscreteModeChoiceTrip trip, SwissPersonVariables personVariables) {
        if (!parameters.isCurrentUtilityModel()) return estimateHomeOriginUtility(trip);
        return Utils.originAtHome(trip, personVariables) ? parameters.pt.betaOriginHome_u : 0.0;
    }

    protected double estimateHomeOriginUtility(DiscreteModeChoiceTrip trip) {
        return Utils.originIsHome(trip) ? parameters.pt.betaOriginHome_u : 0.0;
    }

    protected double estimateWorkDestinationUtility(DiscreteModeChoiceTrip trip) {
        return Utils.destinationIsWork(trip) ? parameters.pt.betaDestinationWork_u : 0.0;
    }

    protected double estimateHomeDestinationUtility(DiscreteModeChoiceTrip trip) {
        return Utils.destinationIsHome(trip) ? parameters.pt.betaDestinationHome_u : 0.0;
    }

    protected double estimateEducationDestinationUtility(DiscreteModeChoiceTrip trip) {
        return Utils.destinationIsEducation(trip) ? parameters.pt.betaDestinationEducation_u : 0.0;
    }

    protected double estimateShoppingDestinationUtility(DiscreteModeChoiceTrip trip) {
        return Utils.destinationIsShopping(trip) ? parameters.pt.betaDestinationShopping_u : 0.0;
    }

    protected double estimateLeisureDestinationUtility(DiscreteModeChoiceTrip trip) {
        return Utils.destinationIsLeisure(trip) ? parameters.pt.betaDestinationLeisure_u : 0.0;
    }

    protected double estimateOtherDestinationUtility(DiscreteModeChoiceTrip trip) {
        return Utils.destinationIsOther(trip) ? parameters.pt.betaDestinationOther_u : 0.0;
    }

    protected double estimateUrbancoreDestinationUtility(DiscreteModeChoiceTrip trip) {
        return Utils.destinationIsUrbanCore(trip) ? parameters.pt.betaUrbancoreDestination_u : 0.0;
    }

    protected double estimateUrbanDestinationUtility(DiscreteModeChoiceTrip trip) {
        return Utils.destinationIsUrban(trip) ? parameters.pt.betaUrbanDestination_u : 0.0;
    }

    protected double estimateRetiredUtility(SwissPersonVariables personVariables) {
        if (parameters.isCurrentUtilityModel()) return 0.0;
        return Utils.isRetired(personVariables) ? parameters.pt.betaRetired_u : 0.0;
    }

    protected double estimateJuniorUtility(SwissPersonVariables personVariables) {
        if (parameters.isCurrentUtilityModel()) return 0.0;
        return Utils.isJunior(personVariables) ? parameters.pt.betaJunior_u : 0.0;
    }

    protected double estimateLowIncomeUtility(SwissPersonVariables personVariables) {
        if (parameters.isCurrentUtilityModel()) return 0.0;
        return Utils.isLowIncome(personVariables, parameters) ? parameters.pt.betaLowIncome_u : 0.0;
    }

    protected double estimateHighIncomeUtility(SwissPersonVariables personVariables) {
        if (parameters.isCurrentUtilityModel()) return 0.0;
        return Utils.isHighIncome(personVariables, parameters) ? parameters.pt.betaHighIncome_u : 0.0;
    }

    protected double estimateShortDistanceUtility(DiscreteModeChoiceTrip trip) {
        if (parameters.isCurrentUtilityModel()) {
            return parameters.pt.betaShortDistance_u * Utils.shortDistanceCurve(trip,
                    parameters.pt.shortDistanceExponent);
        }
        return Utils.isShortDistanceTrip(trip, parameters)? parameters.pt.betaShortDistance_u :0.0;
    }

    protected double estimateServiceQualityUtility(SwissPersonVariables personVariables, DiscreteModeChoiceTrip trip) {
        if (parameters.isCurrentUtilityModel()) {
            return parameters.pt.betaOriginPtQuality_u
                    * Utils.positivePower(Utils.getOriginPtQuality(trip), parameters.pt.originPtQualityExponent)
                    + estimateDestinationPtQualityUtility(trip);
        }
        return estimateHomePtQualityUtility(personVariables) + estimateDestinationPtQualityUtility(trip);
    }

    protected double estimateLongDistanceUtility(DiscreteModeChoiceTrip trip) {
        if (parameters.isCurrentUtilityModel()) return 0.0;
        return Utils.isLongDistanceTrip(trip, parameters)? parameters.pt.betaLongDistance_u :0.0;
    }

    protected double estimateHomePtQualityUtility(SwissPersonVariables personVariables) {
        return parameters.pt.betaHomePtQuality_u
                * Utils.getPtQualityPower(personVariables.ovgk, parameters.pt.homePtQualityExponent);
    }

    protected double estimateDestinationPtQualityUtility(DiscreteModeChoiceTrip trip) {
        return parameters.pt.betaDestinationPtQuality_u
                * Utils.getDestinationPtQualityPower(trip, parameters.pt.destinationPtQualityExponent);
    }

    protected double estimateDensitiesUtility(DiscreteModeChoiceTrip trip) {
        double aggregatedDensities = Utils.getDensitiesAtDestination(trip, parameters);
        return parameters.pt.betaDensities_u * aggregatedDensities;
    }

    protected double estimateCantonUtility(Person person) {
        Object cantonObj = person.getAttributes().getAttribute("cantonName");
        if (cantonObj instanceof String canton) {
            return parameters.swissCanton.pt.getOrDefault(canton, 0.0);
        }
        return 0.0;
    }

    @Override
    public double estimateUtility(Person person, DiscreteModeChoiceTrip trip, List<? extends PlanElement> elements) {
        SwissPersonVariables personVariables = personPredictor.predictVariables(person, trip, elements);
        PtVariables variables = ptPredictor.predictVariables(person, trip, elements);

        double utility = 0.0;
        utility += estimateConstantUtility();
        utility += estimateAccessEgressTimeUtility(variables);
        utility += estimateInVehicleTimeUtility(variables);
        utility += estimateWaitingTimeUtility(variables);
        utility += estimateLineSwitchUtility(variables);
        utility += estimateMonetaryCostUtility(variables, personVariables);
        // person attributes
        utility += estimateAgeUtility(personVariables);
        utility += estimateIncomeUtility(personVariables);
        utility += estimateSexUtility(personVariables);
        utility += estimateRetiredUtility(personVariables);
        utility += estimateJuniorUtility(personVariables);
        utility += estimateLowIncomeUtility(personVariables);
        utility += estimateHighIncomeUtility(personVariables);
        // purposes
        utility += estimateHomeDestinationUtility(trip);
        utility += estimateWorkDestinationUtility(trip);
        utility += estimateEducationDestinationUtility(trip);
        utility += estimateShoppingDestinationUtility(trip);
        utility += estimateLeisureDestinationUtility(trip);
        utility += estimateOtherDestinationUtility(trip);
        // origin
        utility += estimateHomeOriginUtility(trip, personVariables);
        // destination
        utility += estimateDensitiesUtility(trip);
        // region
        utility += estimateRegionalUtility(personVariables);
        // distance
        utility += estimateShortDistanceUtility(trip);
        utility += estimateLongDistanceUtility(trip);
        // location
        utility += estimateUrbanDestinationUtility(trip);
        utility += estimateUrbancoreDestinationUtility(trip);
        // canton
        utility += estimateCantonUtility(person);
        // service quality
        utility += estimateServiceQualityUtility(personVariables, trip);

        if(variablesWriter.isInitiated()) {
            writeVariablesToCsv(person, trip, variables, personVariables, utility);
        }

        return utility;
    }

    private void writeVariablesToCsv(Person person, DiscreteModeChoiceTrip trip, PtVariables ptVariables,
                                     SwissPersonVariables personVariables, double utility) {
        Map<String, String> attributes = new HashMap<>();
        CmdpCalibrationVariables.addCommon(attributes, person, trip, personVariables, parameters,
                ptVariables.euclideanDistance_km);
        attributes.put("homePtQuality", String.valueOf(Utils.getPtQuality(personVariables.ovgk)));
        attributes.put("originPtQuality", String.valueOf(Utils.getOriginPtQuality(trip)));
        attributes.put("destinationPtQuality", String.valueOf(Utils.getDestinationPtQuality(trip)));
        attributes.put("ptRegionalRadius_km", String.valueOf(swissCostParameters.ptRegionalRadius_km));
        attributes.put("inVehicleTime_min", String.valueOf(inVehicleTime(ptVariables)));
        attributes.put("accessEgressTime_min", String.valueOf(acessEgressTime(ptVariables)));
        attributes.put("waitingTime_min", String.valueOf(waitingTime(ptVariables)));
        attributes.put("numberOfLineSwitches", String.valueOf(lineSwitches(ptVariables)));
        attributes.put("cost_MU", String.valueOf(ptVariables.cost_MU));
        variablesWriter.writeVariables("pt", person.getId().toString(), trip.getIndex(),
                trip.getDepartureTime(), utility, attributes);
    }
}
