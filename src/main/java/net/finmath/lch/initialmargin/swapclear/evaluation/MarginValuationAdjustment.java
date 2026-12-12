package net.finmath.lch.initialmargin.swapclear.evaluation;


import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.NavigableMap;
import java.util.TreeMap;

import net.finmath.lch.initialmargin.simulation.modeldata.RandomVariableSeries;
import net.finmath.lch.initialmargin.simulation.modeldata.TenorGridFactory;
import net.finmath.lch.initialmargin.simulation.modeldata.ZeroRateModel;
import net.finmath.lch.initialmargin.simulation.modeldata.TenorGridFactory.GridType;
import net.finmath.lch.initialmargin.simulation.scenarios.CurveScenarios;
import net.finmath.lch.initialmargin.simulation.scenarios.ScenarioFactory;
import net.finmath.lch.initialmargin.simulation.scenarios.ScenarioFactory.Simulation;
import net.finmath.lch.initialmargin.swapclear.aggregationscheme.SchemeStorage;
import net.finmath.lch.initialmargin.swapclear.aggregationscheme.PairsInitialMargin;
import net.finmath.lch.initialmargin.swapclear.aggregationscheme.SchemeStorage.Currency;
import net.finmath.lch.initialmargin.swapclear.aggregationscheme.SchemeStorage.CurveName;
import net.finmath.lch.initialmargin.swapclear.libormodels.ModelFactory;
import net.finmath.lch.initialmargin.swapclear.products.LchSwap;
import net.finmath.lch.initialmargin.swapclear.products.LocalPortfolio;
import net.finmath.lch.initialmargin.swapclear.sensitivities.ForwardAndDiscountSensitivities;
import net.finmath.lch.initialmargin.swapclear.sensitivities.SensitivityComponentsForSwapLeg;
import net.finmath.exception.CalculationException;

import net.finmath.montecarlo.RandomVariableFromDoubleArray;
import net.finmath.montecarlo.interestrate.LIBORModelMonteCarloSimulationModel;
import net.finmath.stochastic.RandomVariable;
import net.finmath.stochastic.Scalar;
import net.finmath.time.FloatingpointDate;
import net.finmath.time.businessdaycalendar.BusinessdayCalendar;
import net.finmath.time.businessdaycalendar.BusinessdayCalendar.DateRollConvention;


public class MarginValuationAdjustment {
	
	public enum InitialMargin  {BASE, FLOOR, PAIRS};
	
	/*
	 * Last date of available zero rate data
	 * LMM's of ModelFactory are calibrated to the same date
	 */
	private static final LocalDateTime REFERENCE_DATE = ModelFactory.REFERENCE_DATE; 

	private static final double NANOSECONDS_TO_SECONDS = 1E09;
	private static final BusinessdayCalendar TARGET = SchemeStorage.getLocalCalendar(Currency.EUR);
	
	public static void main(String args[]) throws CalculationException {
		
		// Get the model under which swaps and MVA is valued
		final LIBORModelMonteCarloSimulationModel liborModel = ModelFactory.getModel(CurveName.EUR_EURIBOR_3M);
		
		// Create ZeroRateModel based on zero rate history and model data
		final ZeroRateModel zeroRateModel = new ZeroRateModel(Currency.EUR, CurveName.EUR_EURIBOR_3M, liborModel,"spreadsheets/EUR_EURIBOR_3M_Input_Data.xlsx");
		
		// Create a portfolio of swaps belonging to the same currency, but not necessarily same index 
		LchSwap swap1 = PortfolioFactory.create5YPayerSwap();
		LchSwap swap2 = PortfolioFactory.create15YReceiverSwap();
		LocalPortfolio swapPortfolio = PortfolioFactory.getSwapPortfolio(swap1, swap2).getLocalPortfolio(Currency.EUR); 

		// Calculate MVA of the portfolio 
		int daysPerStep = 1;
		double fundingSpread = 0.005;
		
//		getMVA(swapPortfolio, zeroRateModel, liborModel, REFERENCE_DATE, daysPerStep, fundingSpread, InitialMargin.FLOOR, false, false);
//		getMVA(swapPortfolio, zeroRateModel, liborModel, REFERENCE_DATE, daysPerStep, fundingSpread, InitialMargin.FLOOR, false, true);
//		getMVA(swapPortfolio, zeroRateModel, liborModel, REFERENCE_DATE, daysPerStep, fundingSpread, InitialMargin.FLOOR, true, false);
//		getMVA(swapPortfolio, zeroRateModel, liborModel, REFERENCE_DATE, daysPerStep, fundingSpread, InitialMargin.FLOOR, true, true);
//		
//		getMVA(swapPortfolio, zeroRateModel, liborModel, REFERENCE_DATE, daysPerStep, fundingSpread, InitialMargin.BASE, false, false);
//		getMVA(swapPortfolio, zeroRateModel, liborModel, REFERENCE_DATE, daysPerStep, fundingSpread, InitialMargin.BASE, false, true);
//		getMVA(swapPortfolio, zeroRateModel, liborModel, REFERENCE_DATE, daysPerStep, fundingSpread, InitialMargin.BASE, true, false);
//		getMVA(swapPortfolio, zeroRateModel, liborModel, REFERENCE_DATE, daysPerStep, fundingSpread, InitialMargin.BASE, true, true);
//		
//		getMVA(swapPortfolio, zeroRateModel, liborModel, REFERENCE_DATE, daysPerStep, fundingSpread, InitialMargin.PAIRS, false, false);
//		getMVA(swapPortfolio, zeroRateModel, liborModel, REFERENCE_DATE, daysPerStep, fundingSpread, InitialMargin.PAIRS, false, true);
//		getMVA(swapPortfolio, zeroRateModel, liborModel, REFERENCE_DATE, daysPerStep, fundingSpread, InitialMargin.PAIRS, true, false);
//		getMVA(swapPortfolio, zeroRateModel, liborModel, REFERENCE_DATE, daysPerStep, fundingSpread, InitialMargin.PAIRS, true, true);
				

	}
	
	
	
    @FunctionalInterface
    interface MarginProfile {
        RandomVariable at(LocalDateTime date) throws CalculationException;
    }

    /**
     * Pathwise funding cost in time-zero units. Take the average only after pairing each
     * path's IM with the change in its own inverse funding numeraire. The spread is an
     * annual decimal, and the cost includes the base rate under the spot numeraire.
     * The start must be available as an IM observation. For simulations without a
     * reference date, the supplied start is assumed to be time zero.
     */
    public static RandomVariable calculateMVA(LocalPortfolio portfolio, ZeroRateModel model,
            LIBORModelMonteCarloSimulationModel simulation, LocalDateTime startDate, int daysPerStep,
            double fundingSpread, InitialMargin type, boolean pathwise, boolean moving) throws CalculationException {
        return integrate(fundingDates(portfolio, startDate, daysPerStep), simulation, fundingSpread,
                marginProfile(portfolio, model, type, pathwise, moving));
    }

    private static MarginProfile marginProfile(LocalPortfolio portfolio, ZeroRateModel model,
            InitialMargin type, boolean pathwise, boolean moving) {
        switch (type) {
        case BASE:  return date -> portfolio.getBaseInitialMargin(date, model, pathwise, moving);
        case FLOOR: return date -> portfolio.getFloorInitialMargin(date, model, pathwise, moving);
        case PAIRS: return date -> portfolio.getPairsInitialMargin(date, model, pathwise, moving);
        default: throw new IllegalArgumentException("Unknown margin type " + type);
        }
    }

    /**
     * Keep the two boundaries. Roll interior calendar steps following on TARGET,
     * without shifting subsequent scheduled dates or repeating an adjusted date.
     */
    static List<LocalDateTime> fundingDates(LocalPortfolio portfolio, LocalDateTime start, int daysPerStep) {
        if (daysPerStep <= 0 || !start.toLocalTime().equals(LocalTime.MIDNIGHT)) {
            throw new IllegalArgumentException("Funding requires a positive day step and a start at midnight.");
        }
        // Payment times on different legs need not have the same schedule origin.
        LocalDateTime maturity = portfolio.getSwaps().stream()
                .map(leg -> FloatingpointDate.getDateFromFloatingPointDate(leg.getReferenceDate(), leg.getLastPaymentDate()))
                .max(LocalDateTime::compareTo)
                .orElseGet(() -> FloatingpointDate.getDateFromFloatingPointDate(start, portfolio.getLastPaymentDate()));
        List<LocalDateTime> dates = new ArrayList<>();
        dates.add(start);
        if (!maturity.isAfter(start)) {
            return dates;
        }
        for (LocalDateTime date = start.plusDays(daysPerStep); date.isBefore(maturity); date = date.plusDays(daysPerStep)) {
            LocalDateTime adjusted = TARGET.getAdjustedDate(date.toLocalDate(), DateRollConvention.FOLLOWING).atStartOfDay();
            if (adjusted.isBefore(maturity) && adjusted.isAfter(dates.get(dates.size() - 1))) {
                dates.add(adjusted);
            }
        }
        dates.add(maturity);
        return dates;
    }

    /** Sum IM(t_i) * (D_f(t_i) - D_f(t_{i+1})), D_f(t) = exp(-spread * t) / N(t). */
    static RandomVariable integrate(List<LocalDateTime> dates, LIBORModelMonteCarloSimulationModel simulation,
            double spread, MarginProfile margin) throws CalculationException {
        if (!Double.isFinite(spread)) {
            throw new IllegalArgumentException("Funding spread must be finite.");
        }
        RandomVariable cost = new Scalar(0.0);
        if (dates.size() < 2) {
            return cost;
        }
        LocalDateTime reference = fundingReference(simulation, dates.get(0));
        if (dates.get(0).isBefore(reference)) {
            throw new IllegalArgumentException("Funding starts before the simulation reference date.");
        }
        RandomVariable left = inverseFundingNumeraire(simulation, reference, dates.get(0), spread);
        for (int i = 1; i < dates.size(); i++) {
            RandomVariable im = margin.at(dates.get(i - 1));
            RandomVariable right = inverseFundingNumeraire(simulation, reference, dates.get(i), spread);
            cost = cost.add(im.mult(left.sub(right)));
            left = right;
        }
        return cost;
    }

    private static LocalDateTime fundingReference(LIBORModelMonteCarloSimulationModel simulation, LocalDateTime start) {
        try {
            LocalDateTime reference = simulation.getReferenceDate();
            return reference != null ? reference : start;
        } catch (UnsupportedOperationException undatedModel) {
            return start;
        }
    }

    private static RandomVariable inverseFundingNumeraire(LIBORModelMonteCarloSimulationModel simulation,
            LocalDateTime reference, LocalDateTime date, double spread) throws CalculationException {
        double time = FloatingpointDate.getFloatingPointDateFromDate(reference, date);
        return simulation.getNumeraire(time).invert().mult(Math.exp(-spread * time));
    }

    public static void getMVA(LocalPortfolio portfolio, ZeroRateModel model, LIBORModelMonteCarloSimulationModel simulation,
            LocalDateTime startDate, int daysPerStep, double fundingSpread, InitialMargin type,
            boolean pathwise, boolean moving) throws CalculationException {
        long startTime = System.nanoTime();
        MarginProfile profile = marginProfile(portfolio, model, type, pathwise, moving);
        RandomVariable cost = integrate(fundingDates(portfolio, startDate, daysPerStep), simulation, fundingSpread, date -> {
            RandomVariable im = profile.at(date);
            System.out.println("Initial Margin as of " + date + ": " + im.getAverage());
            return im;
        });
        report(type.toString(), pathwise, moving, startTime, cost);
    }

    public static void getMVAWithTaylorPnL(LocalPortfolio portfolio, ZeroRateModel model,
            LIBORModelMonteCarloSimulationModel liborModel, LocalDateTime startDate, int daysPerStep, double fundingSpread,
            Simulation simulation, boolean pathwise, boolean moving) throws CalculationException {
        long startTime = System.nanoTime();
        List<LocalDateTime> dates = fundingDates(portfolio, startDate, daysPerStep);
        ForwardAndDiscountSensitivities sensitivities = new ForwardAndDiscountSensitivities(
                new SensitivityComponentsForSwapLeg(portfolio.getSwaps(), model, model),
                TenorGridFactory.getTenorGrid(GridType.INITIAL_MARGIN_RISK_GRID));
        ScenarioFactory scenarios = new ScenarioFactory(model, simulation);
        RandomVariable cost = integrate(dates, liborModel, fundingSpread, date -> getInitialMarginWithTaylorPnL(
                date, model, sensitivities, scenarios, simulation, pathwise, moving));
        report("Taylor PnL " + simulation, pathwise, moving, startTime, cost);
    }

    /** Analytical delta-gamma PnL only, without scenario revaluation. */
    public static RandomVariable getInitialMarginWithTaylorPnL(LocalDateTime evaluationDate, ZeroRateModel zeroRateModel,
            ForwardAndDiscountSensitivities sensitivities, ScenarioFactory scenarios, Simulation simulation,
            boolean pathWiseEvaluation, boolean movingScenarioWindow) throws CalculationException {
        LocalDateTime scenarioDate = movingScenarioWindow ? evaluationDate : zeroRateModel.getReferenceDate();
        RandomVariableSeries pnls = PairsInitialMargin.getScenarioData(
                sensitivities.getDeltaSensitivities(evaluationDate), sensitivities.getGammaSensitivities(evaluationDate),
                scenarios, scenarioDate, simulation, TenorGridFactory.getTenorGrid(GridType.INITIAL_MARGIN_RISK_GRID))
                .getPnlSeries(simulation);
        if (!pathWiseEvaluation) {
            return PairsInitialMargin.getInitialMarginFromLosses(getLosses(pnls, null), simulation);
        }
        double[] margins = new double[zeroRateModel.getNumberOfPaths()];
        for (int path = 0; path < margins.length; path++) {
            margins[path] = PairsInitialMargin.getInitialMarginFromLosses(getLosses(pnls, path), simulation).get(0);
        }
        double time = FloatingpointDate.getFloatingPointDateFromDate(zeroRateModel.getReferenceDate(), evaluationDate);
        return new RandomVariableFromDoubleArray(time, margins);
    }

    public static void getMVAWithFullRevaluation(LocalPortfolio portfolio, ZeroRateModel model,
            LIBORModelMonteCarloSimulationModel liborModel, LocalDateTime startDate, int daysPerStep, double fundingSpread,
            Simulation simulation, boolean pathwise, boolean moving) throws CalculationException {
        long startTime = System.nanoTime();
        List<LocalDateTime> dates = fundingDates(portfolio, startDate, daysPerStep);
        RandomVariable cost = integrate(dates, liborModel, fundingSpread, date -> getInitialMarginWithFullRevaluation(
                date, model, portfolio, null, simulation, pathwise, moving));
        report("Full revaluation " + simulation, pathwise, moving, startTime, cost);
    }

    /** Exhaustive benchmark; sensitivities are retained only for the existing caller signature. */
    public static RandomVariable getInitialMarginWithFullRevaluation(LocalDateTime evaluationDate, ZeroRateModel zeroRateModel,
            LocalPortfolio localPortfolio, ForwardAndDiscountSensitivities sensitivities, Simulation simulation,
            boolean pathWiseEvaluation, boolean movingScenarioWindow) throws CalculationException {
        LocalDateTime scenarioDate = movingScenarioWindow ? evaluationDate : zeroRateModel.getReferenceDate();
        CurveScenarios scenarios = PairsInitialMargin.getCurveScenarios(new ScenarioFactory(zeroRateModel, simulation),
                scenarioDate, TenorGridFactory.getTenorGrid(GridType.INITIAL_MARGIN_RISK_GRID));
        return PairsInitialMargin.getInitialMarginWithFullRevaluation(evaluationDate, zeroRateModel, localPortfolio,
                scenarios, simulation, pathWiseEvaluation);
    }

    /** Piecewise linear benchmark. Intermediate estimates use a future IM sample on each path. */
    public static void getMVAWithInterpolation(LocalPortfolio portfolio, ZeroRateModel model,
            LIBORModelMonteCarloSimulationModel simulation, LocalDateTime startDate, int pointsInBetween, int daysPerStep,
            double fundingSpread, InitialMargin type, boolean pathwise, boolean moving) throws CalculationException {
        long startTime = System.nanoTime();
        List<LocalDateTime> dates = fundingDates(portfolio, startDate, daysPerStep);
        MarginProfile profile = interpolatedProfile(startDate, dates.get(dates.size() - 1), pointsInBetween,
                marginProfile(portfolio, model, type, pathwise, moving));
        RandomVariable cost = integrate(dates, simulation, fundingSpread, profile);
        report("Interpolated " + type, pathwise, moving, startTime, cost);
    }

    static MarginProfile interpolatedProfile(LocalDateTime start, LocalDateTime maturity, int pointsInBetween,
            MarginProfile margin) throws CalculationException {
        if (pointsInBetween < 0) {
            throw new IllegalArgumentException("The number of intermediate IM samples must be nonnegative.");
        }
        NavigableMap<LocalDateTime, RandomVariable> samples = new TreeMap<>();
        long days = ChronoUnit.DAYS.between(start, maturity);
        long intervals = Math.min(days, pointsInBetween + 1L);
        for (long i = 0; i < intervals; i++) {
            // Floor each offset independently, then collapse coincident holiday adjustments.
            LocalDateTime date = start.plusDays(i * days / intervals);
            LocalDateTime adjusted = TARGET.getAdjustedDate(date.toLocalDate(), DateRollConvention.PRECEDING).atStartOfDay();
            if (adjusted.isBefore(start)) {
                adjusted = start;
            }
            if (!samples.containsKey(adjusted)) {
                samples.put(adjusted, margin.at(adjusted));
            }
        }
        // No remaining cashflows at the final payment, even if it is not a business day.
        samples.put(maturity, new Scalar(0.0));
        return date -> {
            var left = samples.floorEntry(date);
            var right = samples.ceilingEntry(date);
            return getInitialMarginWithInterpolation(date, left.getKey(), right.getKey(), left.getValue(), right.getValue());
        };
    }

    public static RandomVariable getInitialMarginWithInterpolation(LocalDateTime evaluationDate,
            LocalDateTime leftBoundary, LocalDateTime rightBoundary, RandomVariable leftValue, RandomVariable rightValue) {
        if (evaluationDate.equals(leftBoundary)) return leftValue;
        if (evaluationDate.equals(rightBoundary)) return rightValue;
        double distance = FloatingpointDate.getFloatingPointDateFromDate(leftBoundary, evaluationDate);
        double width = FloatingpointDate.getFloatingPointDateFromDate(leftBoundary, rightBoundary);
        double weight = distance / width;
        return leftValue.mult(1 - weight).add(rightValue.mult(weight));
    }

    private static void report(String method, boolean pathwise, boolean moving, long startTime, RandomVariable cost) {
        System.out.println("IM type: " + method + " | Evaluation: " + (pathwise ? "Pathwise" : "Average")
                + " | Scenarios: " + (moving ? "Moving" : "Fixed"));
        System.out.println("Elapsed time: " + (System.nanoTime() - startTime) / NANOSECONDS_TO_SECONDS + " seconds");
        System.out.println("MVA: " + cost.getAverage());
        System.out.println();
    }

	private static List<RandomVariable> getLosses(RandomVariableSeries pnLSeries, Integer pathOrState) {
		if (pathOrState == null) {
			return new ArrayList<>(pnLSeries.getSeries().values());
		}
		List<RandomVariable> losses = new ArrayList<>(pnLSeries.getSeries().size());
		for (RandomVariable value : pnLSeries.getSeries().values()) {
			losses.add(new Scalar(value.get(pathOrState)));
		}
		return losses;
	}
		
	
}
