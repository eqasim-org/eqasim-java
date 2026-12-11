package org.eqasim.switzerland.ch_cmdp.routing.tolls;

import org.eqasim.core.components.network_calibration.NetworkCalibrationConfigGroup;
import org.eqasim.core.components.travel_disutility.EqasimTravelDisutilityFactory;
import org.matsim.api.core.v01.TransportMode;
import org.matsim.core.config.Config;
import org.matsim.core.controler.AbstractModule;
import com.google.inject.Provides;
import com.google.inject.Singleton;

public class TollsModule extends AbstractModule {
    @Override
    public void install() {
        bind(borderCrossingLinks.class).in(Singleton.class);
        addTravelDisutilityFactoryBinding(TransportMode.car).to(EqasimTollsTravelDisutilityFactory.class);
        addTravelDisutilityFactoryBinding(TransportMode.truck).to(EqasimTollsTravelDisutilityFactory.class);
    }

    @Provides
    @Singleton
    EqasimTollsTravelDisutilityFactory provideEqasimTollsTravelDisutilityFactory(EqasimTravelDisutilityFactory delegate, Tolls tolls, MarginalCostOfTolls marginalCostOfTolls,
            borderCrossingLinks borderCrossings) {
        return new EqasimTollsTravelDisutilityFactory(delegate, tolls, marginalCostOfTolls, borderCrossings);
    }

    @Provides
    @Singleton
    Tolls provideTolls() {
        return new Tolls();
    }

    @Provides
    @Singleton
    MarginalCostOfTolls provideMarginalCostOfTolls() {
        Config config = getConfig();
        NetworkCalibrationConfigGroup netConfig = NetworkCalibrationConfigGroup.getOrCreate(config);

        double sigma = netConfig.getTollsSigma();
        double valueOfTime = netConfig.getTollsValueOfTime();
        long baseSeed = config.global().getRandomSeed();
        return new MarginalCostOfTolls(sigma, valueOfTime, baseSeed);
    }

}
