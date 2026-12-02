package org.eqasim.core.simulation.mode_choice.utilities.predictors;

import java.util.List;

import org.eqasim.core.simulation.mode_choice.utilities.variables.BaseVariables;
import org.matsim.api.core.v01.population.Person;
import org.matsim.api.core.v01.population.PlanElement;
import org.matsim.contribs.discrete_mode_choice.model.DiscreteModeChoiceTrip;

public abstract class CachedVariablePredictor<T extends BaseVariables> implements VariablePredictor<T> {
	private DiscreteModeChoiceTrip cacheKey = null;
	private T cacheValue = null;
	private List<? extends PlanElement> cacheElements;

	@Override
	public T predictVariables(Person person, DiscreteModeChoiceTrip trip, List<? extends PlanElement> elements) {
		if (trip != cacheKey || (isRouteDependent() && elements != cacheElements)) {
			cacheKey = trip;
			cacheElements = elements;
			cacheValue = predict(person, trip, elements);
		}

		return cacheValue;
	}

	/** Route-dependent predictors must refresh when the same trip is routed for another candidate. */
	protected boolean isRouteDependent() { return false; }

	protected abstract T predict(Person person, DiscreteModeChoiceTrip trip, List<? extends PlanElement> elements);
}
