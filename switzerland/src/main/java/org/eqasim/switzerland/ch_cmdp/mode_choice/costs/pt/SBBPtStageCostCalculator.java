package org.eqasim.switzerland.ch_cmdp.mode_choice.costs.pt;

import java.util.List;

import org.eqasim.core.simulation.mode_choice.utilities.variables.PersonVariables;
import org.eqasim.switzerland.ch_cmdp.mode_choice.utilities.variables.SwissPtLegVariables;

public class SBBPtStageCostCalculator implements PtStageCostCalculator {
    public double mininumPrice     = 3.0;
    public double mininumPriceHalbtax  = 2.20;
    private double[][] distancesAndPrices = {
        {1, 4, 0.4623},
        {5, 14, 0.4393},
        {15, 48, 0.3867},
        {49, 150, 0.2755},
        {151, 200, 0.2670},
        {201, 250, 0.2373},
        {251, 300, 0.2142},
        {301, 480, 0.2087},
        {481, 1500, 0.2061}
    };

    public SBBPtStageCostCalculator() {
    }


    public void setMinimumPrice(double price){
        this.mininumPrice = price;
    }


    public void setMinimumPriceHalbtax(double price){
        this.mininumPriceHalbtax = price;
    }


    public void setDistancePrices(double[][] prices){
        this.distancesAndPrices = prices;
    }


    private static double SBBDistanceRounding(double d) {
        if (d <= 8) {
            return (Math.ceil(d / 4.0) * 4);
        } else if (d <= 30) {
            return (Math.ceil(d / 2.0) * 2);
        } else if (d <= 60) {
            return (Math.ceil(d / 3.0) * 3);
        } else if (d <= 100) {
            return (Math.ceil(d / 4.0) * 4);
        } else if (d <= 150) {
            return (Math.ceil(d / 5.0) * 5);
        } else if (d <= 300) {
            return (Math.ceil(d / 10.0) * 10);
        } else {
            return (Math.ceil(d / 20.0) * 20);
        }
    }

    public double calculatePrice(String authority, List<SwissPtLegVariables> legs, boolean hasHalbtax, PersonVariables personVariables){
        double distance = 0;

        for (SwissPtLegVariables leg : legs){
            distance = distance + leg.getSbbDistance();
        }

        return tariffPrice(distance, hasHalbtax);
    }

    /**
     * The price of the SBB distance tariff for a tariff distance in km (tariff_price in eqasim-switzerland,
     * utils/gtfs_router/pricing.py): the distance rounded up by steps, each km at the price of its band, rounded up,
     * halved with the half fare, never below the minimum. Also for the legs of an operator with a tariff factor
     * (OperatorFares): their km times the factor.
     */
    public double tariffPrice(double distance, boolean hasHalbtax) {
        double price = 0;
        double roundedDistance = SBBDistanceRounding(distance);

        for (double[] bracket : this.distancesAndPrices) {
            int lower = (int) bracket[0];
            int upper = (int) bracket[1];
            double rate = bracket[2];

            if (roundedDistance >= lower) {
                double usedKm = Math.min(roundedDistance, upper) - lower + 1;
                price += usedKm * rate;
            } else {
                break;
            }
        }

        price = PtFareRounding.fareRounding(price, roundedDistance);

        if (hasHalbtax){
            price = price / 2.0;
            price = Math.max(price, this.mininumPriceHalbtax);
        }
        else{
            price = Math.max(price, this.mininumPrice);
        }

        double finalPrice = Math.round(price * 100.0) / 100.0;

        //System.out.println("  Final price for SBB leg: " + price);

        return finalPrice;

    }
    
}
