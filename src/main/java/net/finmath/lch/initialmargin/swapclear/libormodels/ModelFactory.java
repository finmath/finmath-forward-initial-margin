package net.finmath.lch.initialmargin.swapclear.libormodels;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.Month;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeSet;

import net.finmath.lch.initialmargin.simulation.modeldata.HistoricalZeroRateSource;
import net.finmath.lch.initialmargin.swapclear.aggregationscheme.SchemeStorage.CurveName;
import net.finmath.exception.CalculationException;
import net.finmath.marketdata.model.AnalyticModel;
import net.finmath.marketdata.model.AnalyticModelFromCurvesAndVols;
import net.finmath.marketdata.model.curves.Curve;
import net.finmath.marketdata.model.curves.DiscountCurve;
import net.finmath.marketdata.model.curves.DiscountCurveInterpolation;
import net.finmath.marketdata.model.curves.ForwardCurve;
import net.finmath.marketdata.model.curves.ForwardCurveFromDiscountCurve;
import net.finmath.marketdata.model.curves.CurveInterpolation.ExtrapolationMethod;
import net.finmath.marketdata.model.curves.CurveInterpolation.InterpolationEntity;
import net.finmath.marketdata.model.curves.CurveInterpolation.InterpolationMethod;
import net.finmath.montecarlo.BrownianMotion;
import net.finmath.montecarlo.BrownianMotionFromMersenneRandomNumbers;
import net.finmath.montecarlo.RandomVariableFromArrayFactory;
import net.finmath.montecarlo.interestrate.CalibrationProduct;
import net.finmath.montecarlo.interestrate.LIBORMarketModel;
import net.finmath.montecarlo.interestrate.LIBORModelMonteCarloSimulationModel;
import net.finmath.montecarlo.interestrate.LIBORMonteCarloSimulationFromLIBORModel;
import net.finmath.montecarlo.interestrate.models.LIBORMarketModelFromCovarianceModel;
import net.finmath.montecarlo.interestrate.models.covariance.AbstractLIBORCovarianceModelParametric;
import net.finmath.montecarlo.interestrate.models.covariance.BlendedLocalVolatilityModel;
import net.finmath.montecarlo.interestrate.models.covariance.LIBORCorrelationModel;
import net.finmath.montecarlo.interestrate.models.covariance.LIBORCorrelationModelExponentialDecay;
import net.finmath.montecarlo.interestrate.models.covariance.LIBORCovarianceModelFromVolatilityAndCorrelation;
import net.finmath.montecarlo.interestrate.models.covariance.LIBORVolatilityModel;
import net.finmath.montecarlo.interestrate.models.covariance.LIBORVolatilityModelPiecewiseConstant;
import net.finmath.montecarlo.process.EulerSchemeFromProcessModel;
import net.finmath.montecarlo.process.MonteCarloProcess;
import net.finmath.stochastic.RandomVariable;
import net.finmath.time.FloatingpointDate;
import net.finmath.time.TimeDiscretization;
import net.finmath.time.TimeDiscretizationFromArray;
import net.finmath.time.businessdaycalendar.BusinessdayCalendar;
import net.finmath.time.businessdaycalendar.BusinessdayCalendarExcludingWeekends;

public class ModelFactory {

    // Reference date for the undated example factories only.
    public static final LocalDateTime REFERENCE_DATE =  LocalDate.of(2024,  Month.FEBRUARY, 5).atStartOfDay();
    public static final double DEFAULT_MAX_TENOR = 60.0;
    private static final double LIBOR_PERIOD_LENGTH = 0.25;
    private static final double[] VOLATILITY_BUCKETS = { 0.0, 1.0, 2.0, 5.0, 10.0, 20.0, 30.0, 40.0 };
    private static final double CALIBRATED_MATURITY_HORIZON = 40.0;
    private static final double TIME_TICK_SIZE = 1.0 / (365.0 * 24.0 * 60.0 * 60.0);

    /**
     * Build the single-curve spot LMM from the last supplied observation.
     * Volatility is either a constant or the 40Y triangular parameter grid.
     * A grid extends flat along each row past its last calibrated tenor.
     * The observation horizon and the longest rolling tenor are independent.
     */
    public static LIBORModelMonteCarloSimulationModel getModel(CurveName curveName, LocalDate simulationEndDate,
            double maxTenor, BusinessdayCalendar calendar, HistoricalZeroRateSource history,
            double[] volatility, double displacement) throws CalculationException {
        if (curveName != CurveName.EUR_EURIBOR_3M) {
            throw new IllegalArgumentException("Only the EUR 3M curve is supported.");
        }
        requirePositiveFinite(maxTenor, "Maximum tenor");
        if (!Double.isFinite(displacement)) {
            throw new IllegalArgumentException("Displacement must be finite.");
        }
        for (double parameter : volatility) {
            if (!Double.isFinite(parameter)) {
                throw new IllegalArgumentException("Volatility parameters must be finite.");
            }
        }
        LocalDate reference = history.getLastDate();
        TimeDiscretization observationTimes = createBusinessdayTimeDiscretization(reference, simulationEndDate, calendar);
        double horizon = FloatingpointDate.getFloatingPointDateFromDate(reference, simulationEndDate);
        double maturity = Math.ceil((horizon + maxTenor) / LIBOR_PERIOD_LENGTH) * LIBOR_PERIOD_LENGTH;
        double[] tenors = history.getTenors(reference).stream().mapToDouble(Double::doubleValue).toArray();
        if (tenors.length < 2 || tenors[0] <= 0.0) {
            throw new IllegalArgumentException("Supply at least two strictly positive tenor points.");
        }
        double[] rates = new double[tenors.length];
        for (int i = 0; i < rates.length; i++) {
            rates[i] = history.getZeroRate(reference, tenors[i]).get(0);
        }
        AnalyticModel curves = getAnalyticModel(curveName, reference, tenors, rates);
        double[] parameters = volatility.length == 1 ? volatility : extendBaselineVolatility(volatility, maturity);
        return createLIBORMarketModel(100, 1, maturity, LIBOR_PERIOD_LENGTH, observationTimes,
                curves, curveName, parameters, displacement);
    }

    public static TimeDiscretization createBusinessdayTimeDiscretization(LocalDate referenceDate, LocalDate endDate) {
        return createBusinessdayTimeDiscretization(referenceDate, endDate, new BusinessdayCalendarExcludingWeekends());
    }

    /**
     * Daily observation dates in ACT/365, plus the initial and terminal boundary
     * even when either boundary is not a business day. Calendar holidays between
     * these boundaries are included only if accepted by the supplied calendar.
     */
    public static TimeDiscretization createBusinessdayTimeDiscretization(LocalDate referenceDate, LocalDate endDate, BusinessdayCalendar calendar) {
        Objects.requireNonNull(referenceDate, "Reference date");
        Objects.requireNonNull(endDate, "End date");
        Objects.requireNonNull(calendar, "Calendar");
        if (!endDate.isAfter(referenceDate)) {
            throw new IllegalArgumentException("Simulation end date must be after reference date.");
        }
        TreeSet<Double> times = new TreeSet<>();
        times.add(0.0);
        for (LocalDate date = referenceDate.plusDays(1); !date.isAfter(endDate); date = date.plusDays(1)) {
            if (calendar.isBusinessday(date) || date.equals(endDate)) {
                times.add(FloatingpointDate.getFloatingPointDateFromDate(referenceDate, date));
            }
        }
        return new TimeDiscretizationFromArray(times, TIME_TICK_SIZE);
    }

    private static double[] extendBaselineVolatility(double[] calibratedVolatility, double maturityHorizon) {
        List<Double> extended = new ArrayList<>();
        int calibratedIndex = 0;
        for (double time : VOLATILITY_BUCKETS) {
            double lastCalibrated = Double.NaN;
            for (double tenor : VOLATILITY_BUCKETS) {
                if (time + tenor <= CALIBRATED_MATURITY_HORIZON) {
                    if (calibratedIndex >= calibratedVolatility.length) {
                        throw new IllegalArgumentException("Incomplete volatility grid.");
                    }
                    lastCalibrated = calibratedVolatility[calibratedIndex++];
                }
                if (time + tenor <= maturityHorizon) {
                    extended.add(lastCalibrated);
                }
            }
        }
        if (calibratedIndex != calibratedVolatility.length) {
            throw new IllegalArgumentException("Unexpected additional volatility parameters.");
        }
        return extended.stream().mapToDouble(Double::doubleValue).toArray();
    }

    public static LIBORModelMonteCarloSimulationModel createLIBORMarketModel(
            final int numberOfPaths, final int numberOfFactors,
            final double liborRateTimeHorzion, final double liborPeriodLength, final double simulationTimeStep,
            final AnalyticModel curveModel, CurveName curveName, double[] volatility, double displacementParameter) throws CalculationException {
        requirePositiveFinite(liborRateTimeHorzion, "Maturity horizon");
        requirePositiveFinite(simulationTimeStep, "Simulation time step");
        TimeDiscretization simulationTimes = new TimeDiscretizationFromArray(0.0, liborRateTimeHorzion, simulationTimeStep, TimeDiscretizationFromArray.ShortPeriodLocation.SHORT_PERIOD_AT_END);
        return createLIBORMarketModel(numberOfPaths, numberOfFactors, liborRateTimeHorzion, liborPeriodLength, simulationTimes, curveModel, curveName, volatility, displacementParameter);
    }

    /**
     * Creates a model with independent observation and maturity grids. The tenor
     * grid is rounded up to cover the requested maturity horizon. The process
     * grid includes every fixing up to the last observation. Volatility is
     * either one constant or the parameter vector for the resulting finmath grid.
     */
    public static LIBORModelMonteCarloSimulationModel createLIBORMarketModel(
            final int numberOfPaths, final int numberOfFactors,
            final double liborRateTimeHorizon, final double liborPeriodLength, final TimeDiscretization simulationTimes,
            final AnalyticModel curveModel, CurveName curveName, double[] volatility, double displacementParameter) throws CalculationException {
        requirePositiveFinite(liborRateTimeHorizon, "Maturity horizon");
        requirePositiveFinite(liborPeriodLength, "LIBOR period length");
        Objects.requireNonNull(simulationTimes, "Simulation times");
        if (numberOfPaths <= 0 || numberOfFactors <= 0) {
            throw new IllegalArgumentException("Number of paths and factors must be positive.");
        }
        if (simulationTimes.getNumberOfTimeSteps() < 1 || simulationTimes.getTime(0) != 0.0 || simulationTimes.getTime(simulationTimes.getNumberOfTimeSteps()) > liborRateTimeHorizon) {
            throw new IllegalArgumentException("Simulation grid must start at zero and end within the maturity horizon.");
        }

        final ForwardCurve forwardCurve = curveModel.getForwardCurve("ForwardCurveFromDiscountCurve("+ curveName.toString() +",3M)");
        final DiscountCurve discountCurve = curveModel.getDiscountCurve(curveName.toString());

        final TimeDiscretizationFromArray liborPeriodDiscretization = new TimeDiscretizationFromArray(
                0.0, (int) Math.ceil(liborRateTimeHorizon / liborPeriodLength), liborPeriodLength);
        // The spot numeraire needs each fixing on its own date, even on a coarse observation grid.
        final TimeDiscretization processTimes = simulationTimes.union(
                liborPeriodDiscretization.filter(t -> t <= simulationTimes.getLastTime()));
        final BrownianMotion brownianMotion = new BrownianMotionFromMersenneRandomNumbers(processTimes, numberOfFactors, numberOfPaths, 31415 /* seed */);

        // Create a volatility model: Piecewise constant volatility
        LIBORVolatilityModel volatilityModel = new LIBORVolatilityModelPiecewiseConstant(new RandomVariableFromArrayFactory(), processTimes, liborPeriodDiscretization, new TimeDiscretizationFromArray(VOLATILITY_BUCKETS), new TimeDiscretizationFromArray(VOLATILITY_BUCKETS), volatility, false);

        // Create a correlation model
        LIBORCorrelationModel correlationModel = new LIBORCorrelationModelExponentialDecay(processTimes, liborPeriodDiscretization, numberOfFactors, 0.05, false);

        // Create a covariance model
        AbstractLIBORCovarianceModelParametric covarianceModelParametric = new LIBORCovarianceModelFromVolatilityAndCorrelation(processTimes, liborPeriodDiscretization, volatilityModel, correlationModel);

        // Blend the local volatility with the supplied displacement parameter.
        AbstractLIBORCovarianceModelParametric covarianceModelBlended = new BlendedLocalVolatilityModel(new RandomVariableFromArrayFactory(), covarianceModelParametric, displacementParameter, false);

        // Set model properties
        final Map<String, String> properties = new HashMap<>();

        // Choose the simulation measure
        properties.put("measure", LIBORMarketModelFromCovarianceModel.Measure.SPOT.name());

        // Evolve the forwards in normal state space.
        properties.put("stateSpace", LIBORMarketModelFromCovarianceModel.StateSpace.NORMAL.name());

        // Empty array of calibration items - hence, model will use given covariance
        final CalibrationProduct[] calibrationItems = new CalibrationProduct[0];

        /*
         * Create corresponding LIBOR Market Model
         */
        final LIBORMarketModel liborMarketModel = new LIBORMarketModelFromCovarianceModel(
                liborPeriodDiscretization, curveModel, forwardCurve, discountCurve,
                new RandomVariableFromArrayFactory(), covarianceModelBlended, calibrationItems, properties) {
            private static final long serialVersionUID = 1L;

            @Override
            public RandomVariable getNumeraire(MonteCarloProcess process, double time) throws CalculationException {
                RandomVariable numeraire = super.getNumeraire(process, time);
                if (time <= 0.0 || getDiscountCurve() == null) {
                    return numeraire;
                }
                // finmath 6.0.19 matches discount factors on the LIBOR grid and interpolates
                // log discounts in between. Match the actual curve at each observation instead.
                // This spot model has N(0) = 1 and equally weighted paths.
                double discount = getDiscountCurve().getDiscountFactor(getAnalyticModel(), time);
                return numeraire.mult(numeraire.invert().getAverage() / discount);
            }
        };

        final EulerSchemeFromProcessModel process = new EulerSchemeFromProcessModel(liborMarketModel, brownianMotion);

        return new LIBORMonteCarloSimulationFromLIBORModel(process);
    }

    private static void requirePositiveFinite(double value, String name) {
        if (!Double.isFinite(value) || value <= 0.0) {
            throw new IllegalArgumentException(name + " must be finite and positive.");
        }
    }

    public static AnalyticModel getAnalyticModel(CurveName curveName, double[] zeroRateFixings, double[] zeroRates) {
        return getAnalyticModel(curveName, REFERENCE_DATE.toLocalDate(), zeroRateFixings, zeroRates);
    }

    private static AnalyticModel getAnalyticModel(CurveName curveName, LocalDate referenceDate,
            double[] zeroRateFixings, double[] zeroRates) {
        // Create a discount curve
        final DiscountCurveInterpolation discountCurveInterpolation = DiscountCurveInterpolation.createDiscountCurveFromZeroRates(
                curveName.toString() /* name */,
                referenceDate,
                zeroRateFixings /* maturities */,
                zeroRates       /* rates */,
                InterpolationMethod.LINEAR,
                ExtrapolationMethod.CONSTANT,
                // Linear continuously compounded zero rates, with flat zero-rate
                // tails, as in StochasticCurve. finmath omits the dummy t=0 point
                // for this entity and still returns P(0)=1.
                InterpolationEntity.LOG_OF_VALUE_PER_TIME
                );

        // Single curve setup
        final ForwardCurve  forwardCurveFromDiscountCurve = new ForwardCurveFromDiscountCurve(
                discountCurveInterpolation.getName(),
                referenceDate,
                "3M");

        return new AnalyticModelFromCurvesAndVols(new Curve[] { discountCurveInterpolation, forwardCurveFromDiscountCurve });
    }

}
