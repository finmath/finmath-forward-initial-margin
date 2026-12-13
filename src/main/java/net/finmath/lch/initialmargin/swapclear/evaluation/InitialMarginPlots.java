package net.finmath.lch.initialmargin.swapclear.evaluation;

import java.time.LocalDateTime;

import net.finmath.exception.CalculationException;
import net.finmath.lch.initialmargin.simulation.modeldata.ZeroRateModel;
import net.finmath.lch.initialmargin.swapclear.aggregationscheme.SchemeStorage;
import net.finmath.lch.initialmargin.swapclear.aggregationscheme.SchemeStorage.Currency;
import net.finmath.lch.initialmargin.swapclear.evaluation.MarginValuationAdjustment.InitialMargin;
import net.finmath.lch.initialmargin.swapclear.products.LocalPortfolio;
import net.finmath.montecarlo.RandomVariableFromDoubleArray;
import net.finmath.plots.DoubleToRandomVariableFunction;
import net.finmath.plots.PlotProcess2D;
import net.finmath.stochastic.RandomVariable;
import net.finmath.time.FloatingpointDate;
import net.finmath.time.TimeDiscretization;
import net.finmath.time.TimeDiscretizationFromArray;
import net.finmath.time.TimeDiscretizationFromArray.ShortPeriodLocation;
import net.finmath.time.businessdaycalendar.BusinessdayCalendar;

/** Forward IM plots for a supplied portfolio and zero-rate model. */
public final class InitialMarginPlots {
    private static final BusinessdayCalendar TARGET = SchemeStorage.getLocalCalendar(Currency.EUR);

    private InitialMarginPlots() {
    }

    /**
     * Prepare up to 100 IM paths from the model reference date through the final payment.
     * The step size is in ACT/365 years. Call {@code show()} or an export method on the result.
     */
    public static PlotProcess2D plotIMPaths(InitialMargin type, boolean pathwise, boolean moving,
            ZeroRateModel model, LocalPortfolio portfolio, double stepSize) {
        LocalDateTime reference = model.getReferenceDate();
        TimeDiscretization times = plotTimes(reference, portfolio, stepSize);
        int displayedPaths = Math.min(100, model.getNumberOfPaths());
        DoubleToRandomVariableFunction paths = time -> {
            if (time >= times.getLastTime()) {
                return new RandomVariableFromDoubleArray(time, new double[displayedPaths]);
            }
            LocalDateTime date = getObservationDate(reference, time);
            RandomVariable margin = getInitialMargin(date, model, portfolio, type, pathwise, moving);
            // The plotter draws only the paths stored explicitly in each random variable.
            return margin.isDeterministic()
                    ? new RandomVariableFromDoubleArray(time, displayedPaths, margin.get(0)) : margin;
        };
        return new PlotProcess2D(times, paths, displayedPaths)
                .setTitle(type + " IM with " + (pathwise ? "pathwise" : "average") + " evaluation and "
                        + (moving ? "moving" : "fixed") + " scenarios")
                .setXAxisLabel("Years from " + reference.toLocalDate())
                .setYAxisLabel("Initial margin (" + portfolio.getCurrency() + ")");
    }

    static TimeDiscretization plotTimes(LocalDateTime reference, LocalPortfolio portfolio, double stepSize) {
        if (!Double.isFinite(stepSize) || stepSize <= 0.0) {
            throw new IllegalArgumentException("The plot step must be positive and finite.");
        }
        LocalDateTime maturity = portfolio.getSwaps().stream()
                .flatMap(leg -> leg.getSchedule().getPeriods().stream())
                .map(period -> period.getPayment().atStartOfDay())
                .max(LocalDateTime::compareTo).orElse(reference);
        if (!maturity.isAfter(reference)) {
            throw new IllegalArgumentException("The portfolio has no future payments to plot.");
        }
        double end = FloatingpointDate.getFloatingPointDateFromDate(reference, maturity);
        return new TimeDiscretizationFromArray(0.0, end, stepSize, ShortPeriodLocation.SHORT_PERIOD_AT_END);
    }

    /** Use the preceding TARGET observation without going before the initial model state. */
    static LocalDateTime getObservationDate(LocalDateTime reference, double time) {
        LocalDateTime date = FloatingpointDate.getDateFromFloatingPointDate(reference, time)
                .toLocalDate().atStartOfDay();
        while (date.isAfter(reference) && !TARGET.isBusinessday(date.toLocalDate())) {
            date = date.minusDays(1);
        }
        return date;
    }

    private static RandomVariable getInitialMargin(LocalDateTime date, ZeroRateModel model,
            LocalPortfolio portfolio, InitialMargin type, boolean pathwise, boolean moving) throws CalculationException {
        switch (type) {
        case FLOOR: return portfolio.getFloorInitialMargin(date, model, pathwise, moving);
        case BASE:  return portfolio.getBaseInitialMargin(date, model, pathwise, moving);
        case PAIRS: return portfolio.getPairsInitialMargin(date, model, pathwise, moving);
        default: throw new IllegalArgumentException("Unknown margin type " + type);
        }
    }
}
