package net.finmath.lch.initialmargin.swapclear.libormodels;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

import java.time.LocalDate;
import java.util.TreeMap;
import java.util.stream.IntStream;

import net.finmath.lch.initialmargin.simulation.modeldata.HistoricalZeroRateSource;
import net.finmath.lch.initialmargin.simulation.modeldata.SimulatedZeroRateSource;
import net.finmath.lch.initialmargin.simulation.modeldata.StochasticCurve;
import net.finmath.stochastic.Scalar;
import net.finmath.time.businessdaycalendar.BusinessdayCalendarExcludingWeekends;

import org.junit.Test;

import net.finmath.exception.CalculationException;
import net.finmath.lch.initialmargin.swapclear.aggregationscheme.SchemeStorage.CurveName;
import net.finmath.marketdata.model.AnalyticModel;
import net.finmath.marketdata.model.curves.DiscountCurve;
import net.finmath.montecarlo.interestrate.LIBORModelMonteCarloSimulationModel;
import net.finmath.montecarlo.interestrate.models.LIBORMarketModelFromCovarianceModel;
import net.finmath.montecarlo.interestrate.models.covariance.BlendedLocalVolatilityModel;
import net.finmath.montecarlo.interestrate.models.covariance.LIBORCovarianceModelFromVolatilityAndCorrelation;
import net.finmath.montecarlo.interestrate.models.covariance.LIBORVolatilityModel;
import net.finmath.stochastic.RandomVariable;
import net.finmath.time.FloatingpointDate;
import net.finmath.time.TimeDiscretization;
import net.finmath.time.TimeDiscretizationFromArray;
import net.finmath.time.businessdaycalendar.BusinessdayCalendarExcludingTARGETHolidays;

public class ModelFactoryScenarioGridTest {

    private static final CurveName CURVE = CurveName.EUR_EURIBOR_3M;
    private static final LocalDate REFERENCE = ModelFactory.REFERENCE_DATE.toLocalDate();

    @Test
    public void defaultWeekdayGridIncludesWeekdayHolidaysAndUsesAct365() {
        LocalDate start = LocalDate.of(2024, 3, 28);
        TimeDiscretization times = ModelFactory.createBusinessdayTimeDiscretization(start, LocalDate.of(2024, 4, 3));

        assertEquals(5, times.getNumberOfTimes());
        assertContainsDate(times, start, LocalDate.of(2024, 3, 29)); // Good Friday is a weekday.
        assertContainsDate(times, start, LocalDate.of(2024, 4, 1)); // Easter Monday is a weekday.
        assertTrue(times.getTimeIndex(2.0 / 365) < 0);
        assertTrue(times.getTimeIndex(3.0 / 365) < 0);
        assertEquals(6.0 / 365, times.getTime(times.getNumberOfTimeSteps()), 1E-15);
    }

    @Test
    public void explicitTargetCalendarExcludesInteriorHolidays() {
        LocalDate start = LocalDate.of(2024, 3, 28);
        TimeDiscretization times = ModelFactory.createBusinessdayTimeDiscretization(start, LocalDate.of(2024, 4, 3),
                new BusinessdayCalendarExcludingTARGETHolidays());

        assertEquals(3, times.getNumberOfTimes());
        assertTrue(times.getTimeIndex(1.0 / 365) < 0);
        assertTrue(times.getTimeIndex(4.0 / 365) < 0);
        assertContainsDate(times, start, LocalDate.of(2024, 4, 2));
    }

    @Test
    public void calendarBoundariesAndLeapDayAreRepresentedExactly() {
        LocalDate start = LocalDate.of(2024, 2, 28);
        LocalDate end = LocalDate.of(2024, 3, 3); // The terminal boundary may fall on a Sunday.
        TimeDiscretization times = ModelFactory.createBusinessdayTimeDiscretization(start, end);

        assertEquals(4, times.getNumberOfTimes());
        assertContainsDate(times, start, LocalDate.of(2024, 2, 29));
        assertContainsDate(times, start, end);
    }

    @Test
    public void modelIncludesFixingsAndCoversRollingSixtyYearTenors() throws CalculationException {
        LocalDate end = REFERENCE.plusDays(94);
        LIBORModelMonteCarloSimulationModel model = simulation(end, 60.0, new double[] {0.01});
        double observationTime = FloatingpointDate.getFloatingPointDateFromDate(REFERENCE, end);

        assertContainsDate(model.getTimeDiscretization(), REFERENCE, end);
        assertTrue(model.getTimeDiscretization().getTimeIndex(0.25) >= 0);
        assertEquals(60.5, model.getLiborPeriod(model.getNumberOfLibors()), 0.0);
        RandomVariable longForward = model.getForwardRate(observationTime, observationTime, observationTime + 60.0);
        assertTrue(Double.isFinite(longForward.getAverage()));
        assertTrue("Long-tenor forwards must evolve on the simulated paths.", longForward.getVariance() > 0.0);
    }

    @Test
    public void twoWeekForwardEndingAtOneYearUsesTheExactLiborBoundary() throws CalculationException {
        // On the daily grid, 351 days + 14 days can be one floating-point step below 1.0.
        LocalDate observation = REFERENCE.plusDays(351);
        LIBORModelMonteCarloSimulationModel model = simulation(observation, 1.0, new double[] {0.01});
        SimulatedZeroRateSource source = new SimulatedZeroRateSource(model, REFERENCE, 1.0);
        double time = model.getTimeDiscretization().getLastTime();
        double tenor = 14.0 / 365.0;
        RandomVariable expected = model.getForwardRate(time, time, 1.0).mult(tenor).add(1.0).log().div(tenor);
        RandomVariable actual = source.getZeroRate(observation, tenor);
        assertEquals(0.0, expected.sub(actual).abs().getMax(), 1E-12);
    }

    @Test
    public void defaultHorizonExtendsVolatilityWithoutSimulatingTheFullModel() throws CalculationException {
        double[] volatilityGrid = IntStream.rangeClosed(1, 48).mapToDouble(i -> 0.0001 * i).toArray();
        LIBORModelMonteCarloSimulationModel model = simulation(REFERENCE.plusYears(20), 60.0, volatilityGrid);
        double end = FloatingpointDate.getFloatingPointDateFromDate(REFERENCE, REFERENCE.plusYears(20));
        assertEquals(end, model.getTimeDiscretization().getTime(model.getTimeDiscretization().getNumberOfTimeSteps()), 1E-13);
        assertEquals(80.25, model.getLiborPeriod(model.getNumberOfLibors()), 0.0);

        LIBORMarketModelFromCovarianceModel lmm = (LIBORMarketModelFromCovarianceModel) model.getModel();
        BlendedLocalVolatilityModel blended = (BlendedLocalVolatilityModel) lmm.getCovarianceModel();
        LIBORVolatilityModel volatility = ((LIBORCovarianceModelFromVolatilityAndCorrelation)
                blended.getBaseCovarianceModel()).getVolatilityModel();
        int timeIndex = model.getTimeDiscretization().getTimeIndex(1.0);
        double lastCalibrated = volatility.getVolatility(timeIndex, model.getLiborPeriodIndex(31.0)).doubleValue();
        assertEquals(volatilityGrid[14], lastCalibrated, 0.0);
        assertEquals(lastCalibrated, volatility.getVolatility(timeIndex, model.getLiborPeriodIndex(60.0)).doubleValue(), 0.0);
    }

    @Test
    public void analyticAndLmmZeroRatesUseLinearInterpolationAndFlatTails() throws CalculationException {
        AnalyticModel curves = ModelFactory.getAnalyticModel(CURVE,
                new double[] { 0.0, 0.25, 1.0, 2.0 }, new double[] { 0.0, 0.04, 0.03, 0.02 });
        DiscountCurve discount = curves.getDiscountCurve(CURVE.toString());
        LIBORModelMonteCarloSimulationModel model = ModelFactory.createLIBORMarketModel(1, 1, 3.0, 0.25,
                new TimeDiscretizationFromArray(0.0, 0.01), curves, CURVE, new double[] { 0.0 }, 0.5);
        assertEquals(1.0, discount.getDiscountFactor(curves, 0.0), 0.0);
        double[] tenors = { 1.0 / 365, 0.125, 0.25, 0.625, 1.0, 1.25, 2.0, 2.5 };
        double[] expected = { 0.04, 0.04, 0.04, 0.035, 0.03, 0.0275, 0.02, 0.02 };
        for (int i = 0; i < tenors.length; i++) {
            double tenor = tenors[i];
            assertEquals(expected[i], -Math.log(discount.getDiscountFactor(curves, tenor)) / tenor, 1E-13);
            assertEquals(expected[i], Math.log1p(tenor * model.getForwardRate(0.0, 0.0, tenor).doubleValue()) / tenor, 1E-13);
        }
    }

    @Test
    public void customObservationGridSupportsProjectionPastTheFirstFixing() throws CalculationException {
        LocalDate end = REFERENCE.plusDays(120);
        TimeDiscretization observations = ModelFactory.createBusinessdayTimeDiscretization(REFERENCE, end);
        AnalyticModel curves = ModelFactory.getAnalyticModel(CURVE, new double[] {0.25, 2.0}, new double[] {0.02, 0.02});
        var model = ModelFactory.createLIBORMarketModel(8, 1, 2.0, 0.25, observations,
                curves, CURVE, new double[] {0.01}, 0.5);
        TimeDiscretization times = model.getTimeDiscretization();
        assertEquals(observations.getLastTime(), times.getLastTime(), 0.0);
        assertTrue(times.getTimeIndex(0.25) >= 0);
        for (double observation : observations) {
            assertTrue(times.getTimeIndex(observation) >= 0);
        }
        var source = new SimulatedZeroRateSource(model, REFERENCE, 2.0);
        assertTrue(Double.isFinite(source.getZeroRate(end, 0.25).getAverage()));
    }

    @Test
    public void coarseTimeStepsIncludeFixingsAndInvalidHorizonsFailEarly() throws CalculationException {
        AnalyticModel curves = ModelFactory.getAnalyticModel(CURVE, new double[] { 1.0, 2.0 }, new double[] { 0.02, 0.02 });
        LIBORModelMonteCarloSimulationModel model = ModelFactory.createLIBORMarketModel(1, 1, 2.0, 0.25,
                0.375, curves, CURVE, new double[] { 0.0 }, 0.5);
        assertTrue(model.getTimeDiscretization().getTimeIndex(0.375) >= 0);
        for (int i = 0; i <= 8; i++) {
            assertTrue(model.getTimeDiscretization().getTimeIndex(i * 0.25) >= 0);
        }
        assertThrows(IllegalArgumentException.class, () -> simulation(REFERENCE, 1.0, new double[] {0.01}));
        assertThrows(IllegalArgumentException.class, () -> simulation(REFERENCE.plusDays(1), Double.NaN, new double[] {0.01}));
        assertThrows(IllegalArgumentException.class, () -> ModelFactory.createLIBORMarketModel(1, 1, 1.0, 0.25,
                new TimeDiscretizationFromArray(0.0, 2.0), curves, CURVE, new double[] { 0.0 }, 0.5));
    }

    @Test
    public void rejectsMalformedVolatilityInputs() {
        for (double[] invalid : new double[][] { {}, {Double.NaN}, new double[47], new double[49] }) {
            assertThrows(IllegalArgumentException.class, () -> simulation(REFERENCE.plusDays(1), 60.0, invalid));
        }
    }

    private static LIBORModelMonteCarloSimulationModel simulation(LocalDate end, double maxTenor, double[] volatility)
            throws CalculationException {
        StochasticCurve curve = new StochasticCurve();
        curve.addRate(0.25, new Scalar(0.02));
        curve.addRate(10.0, new Scalar(0.03));
        HistoricalZeroRateSource history = new HistoricalZeroRateSource(
                new TreeMap<>(java.util.Map.of(REFERENCE.atStartOfDay(), curve)));
        return ModelFactory.getModel(CURVE, end, maxTenor, new BusinessdayCalendarExcludingWeekends(),
                history, volatility, 0.5);
    }

    private static void assertContainsDate(TimeDiscretization times, LocalDate start, LocalDate date) {
        double time = FloatingpointDate.getFloatingPointDateFromDate(start, date);
        int index = times.getTimeIndex(time);
        assertTrue("Missing observation date " + date, index >= 0);
        assertEquals(time, times.getTime(index), 1E-14);
    }
}
