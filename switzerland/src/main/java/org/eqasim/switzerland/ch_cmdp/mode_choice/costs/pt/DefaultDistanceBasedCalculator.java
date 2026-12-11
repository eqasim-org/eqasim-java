package org.eqasim.switzerland.ch_cmdp.mode_choice.costs.pt;

import java.util.ArrayList;
import java.util.List;

import org.eqasim.core.simulation.mode_choice.utilities.variables.PersonVariables;
import org.eqasim.switzerland.ch_cmdp.mode_choice.utilities.variables.SwissPtLegVariables;

public class DefaultDistanceBasedCalculator implements PtStageCostCalculator {
    public double pricePerKm;
    public double flatRatePrice;
    public double priceDecreasePerKm2;


    public DefaultDistanceBasedCalculator(double pricePerKm, double flatRatePrice, double priceDecreasePerKm2) {
        this.pricePerKm          = pricePerKm;
        this.flatRatePrice       = flatRatePrice;
        this.priceDecreasePerKm2 = priceDecreasePerKm2;
    }


    public DefaultDistanceBasedCalculator(){
        this.priceDecreasePerKm2 = 0;
        this.flatRatePrice = 0;
        this.pricePerKm = 0;
    }


    public void setFlatRatePrice(double basePrice){
        this.flatRatePrice = basePrice;
    }


    public void setPricePerKM(double pricePerKm){
        this.pricePerKm = pricePerKm;
    }


    public void setPower2Term(double n){
        this.priceDecreasePerKm2 = n;
    }

    /**
     * The fares of the operators with a tariff factor (operatorFare of the pricing description), priced on the SBB
     * distance tariff of tariff: set by PricingDescriptionReader. Without them, every leg is priced by the curve.
     */
    public void setOperatorFares(OperatorFares operatorFares, SBBPtStageCostCalculator tariff) {
        this.operatorFares = operatorFares;
        this.tariff = tariff;
    }

    private OperatorFares operatorFares = OperatorFares.NONE;
    private SBBPtStageCostCalculator tariff = null;

    /**
     * The price of legs in no fare network (default_price in eqasim-switzerland, utils/gtfs_router/pricing.py): the legs
     * of an operator with a tariff factor are one ticket on the SBB distance tariff, for the sum of their km times their
     * factor; the others a fixed part + a price per km + a price per km², halved with the half fare, rounded up. Both
     * are added up if a ticket has both.
     */
    public double calculatePrice(String authority, List<SwissPtLegVariables> legs, boolean hasHalbtax, PersonVariables personVariables){
        double tariffKm = 0.0;
        boolean anyTariff = false;
        List<SwissPtLegVariables> rest = new ArrayList<>(legs.size());
        for (SwissPtLegVariables leg : legs) {
            Double factor = tariff == null ? null : operatorFares.factor(leg.route);
            if (factor != null) {
                tariffKm += factor * leg.getNetworkDistance() / 1000.0;
                anyTariff = true;
            } else {
                rest.add(leg);
            }
        }
        if (!anyTariff) {
            return curvePrice(legs, hasHalbtax);
        }
        double price = tariff.tariffPrice(tariffKm, hasHalbtax);
        return rest.isEmpty() ? price : PtFareRounding.roundToCents(price + curvePrice(rest, hasHalbtax));
    }

    /** The tariff km per km of a leg (its operatorFare), or null: none, or no operator fares. */
    public Double tariffFactor(SwissPtLegVariables leg) {
        return tariff == null ? null : operatorFares.factor(leg.route);
    }

    /** The distanceBasedDefault price of legs. */
    private double curvePrice(List<SwissPtLegVariables> legs, boolean hasHalbtax) {
        double distance = 0;

        for (SwissPtLegVariables leg : legs){
            distance = distance + leg.getNetworkDistance();
        }

        distance = distance / 1000.0; //convert in km

        double price = this.flatRatePrice;
        price += this.pricePerKm * distance;
        price += this.priceDecreasePerKm2 * distance * distance;

        if (hasHalbtax){
            price = price / 2;
        }

        return PtFareRounding.roundToCents(PtFareRounding.fareRounding(price, distance));

    }
    
}
