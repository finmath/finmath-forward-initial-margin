package net.finmath.lch.initialmargin.swapclear.evaluation;

import static net.finmath.lch.initialmargin.swapclear.evaluation.MarginValuationAdjustment.calculateMVA;
import static net.finmath.lch.initialmargin.swapclear.evaluation.MarginValuationAdjustment.fundingDates;
import static net.finmath.lch.initialmargin.swapclear.evaluation.MarginValuationAdjustment.integrate;
import static net.finmath.lch.initialmargin.swapclear.evaluation.MarginValuationAdjustment.interpolatedProfile;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

import java.lang.reflect.Proxy;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.TreeMap;
import java.util.function.DoubleFunction;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import net.finmath.lch.initialmargin.simulation.modeldata.HistoricalZeroRateSource;
import net.finmath.lch.initialmargin.simulation.modeldata.StochasticCurve;
import net.finmath.lch.initialmargin.simulation.modeldata.ZeroRateModel;
import net.finmath.lch.initialmargin.simulation.scenarios.ScenarioFactory.Simulation;
import net.finmath.lch.initialmargin.swapclear.aggregationscheme.SchemeStorage.Currency;
import net.finmath.lch.initialmargin.swapclear.aggregationscheme.SchemeStorage.CurveName;
import net.finmath.lch.initialmargin.swapclear.evaluation.MarginValuationAdjustment.InitialMargin;
import net.finmath.lch.initialmargin.swapclear.evaluation.MarginValuationAdjustment.MarginProfile;
import net.finmath.lch.initialmargin.swapclear.libormodels.ModelFactory;
import net.finmath.lch.initialmargin.swapclear.products.LchSwap;
import net.finmath.lch.initialmargin.swapclear.products.LocalPortfolio;
import net.finmath.lch.initialmargin.swapclear.products.components.LchNotionalFromConstant;
import net.finmath.lch.initialmargin.swapclear.products.components.LchSwapLeg;
import net.finmath.montecarlo.RandomVariableFromDoubleArray;
import net.finmath.montecarlo.interestrate.LIBORModelMonteCarloSimulationModel;
import net.finmath.stochastic.RandomVariable;
import net.finmath.stochastic.Scalar;
import net.finmath.time.Period;
import net.finmath.time.ScheduleFromPeriods;
import net.finmath.time.businessdaycalendar.BusinessdayCalendarExcludingTARGETHolidays;
import net.finmath.time.daycount.DayCountConvention_ACT_365;

public class MarginValuationAdjustmentTest {
    private static final LocalDateTime FRIDAY = LocalDate.of(2025, 11, 7).atStartOfDay();
    private static final double SPREAD = 0.005;

    @Rule
    public final TemporaryFolder temporaryFolder = new TemporaryFolder();

    @Test
    public void localParametersUseTheLastHistoryDateAndRejectMismatchedOrInvalidInputs() throws Exception {
        LocalDateTime asOf = LocalDate.of(2022, 1, 10).atStartOfDay();
        StochasticCurve curve = new StochasticCurve();
        curve.addRate(0.25, new Scalar(0.02));
        curve.addRate(10.0, new Scalar(0.03));
        var history = new HistoricalZeroRateSource(new TreeMap<>(java.util.Map.of(asOf, curve)));
        var calendar = new BusinessdayCalendarExcludingTARGETHolidays();
        LocalDate maturity = asOf.toLocalDate().plusDays(2);
        Path parameters = temporaryFolder.newFile().toPath();
        String settings = "referenceDate=2022-01-10\nvolatility=0.01\ndisplacement=0.5\n";
        Files.writeString(parameters, settings);
        var simulation = MarginValuationAdjustment.loadSimulation(history, maturity, calendar, parameters);
        assertEquals(asOf, simulation.getReferenceDate());
        assertEquals(0.02, Math.log1p(simulation.getForwardRate(0.0, 0.0, 0.25).get(0) * 0.25) / 0.25, 1E-12);

        for (String invalid : List.of(settings.replace("2022-01-10", "2022-01-11"), settings.replace("0.01", "bad"),
                settings.replace("0.5", "NaN"), settings.replace("0.01", "0.01,"))) {
            Files.writeString(parameters, invalid);
            assertThrows(IllegalArgumentException.class,
                    () -> MarginValuationAdjustment.loadSimulation(history, maturity, calendar, parameters));
        }
    }

    @Test
    public void spotFundingMatchesTheSuppliedCurveBetweenQuarterlyFixings() throws Exception {
        LocalDateTime start = LocalDate.of(2025, 11, 3).atStartOfDay();
        StochasticCurve curve = new StochasticCurve();
        curve.addRate(30.0 / 365, new Scalar(0.01));
        curve.addRate(0.25, new Scalar(0.02));
        curve.addRate(0.50, new Scalar(0.045));
        var history = new HistoricalZeroRateSource(new TreeMap<>(java.util.Map.of(start, curve)));
        for (double volatility : new double[] {0.0, 0.015}) {
            var simulation = ModelFactory.getModel(CurveName.EUR_EURIBOR_3M, start.toLocalDate().plusDays(135),
                    2.0, new BusinessdayCalendarExcludingTARGETHolidays(), history, new double[] {volatility}, 0.5);
            var cost = integrate(List.of(start, start.plusDays(30)), simulation, 0.0, date -> new Scalar(10_000));
            assertEquals(-10_000 * Math.expm1(-0.01 * 30 / 365), cost.getAverage(), 1E-8);

            double time = 135.0 / 365;
            double rate = 0.02 + (0.045 - 0.02) * (time - 0.25) / 0.25;
            RandomVariable discount = simulation.getNumeraire(time).invert();
            assertEquals(Math.exp(-rate * time), discount.getAverage(), 1E-13);
            if (volatility > 0.0) {
                assertTrue(discount.getVariance() > 0.0);
            }
        }
    }

    @Test
    public void constantPairsMarginTelescopesFromFridayThroughWednesday() throws Exception {
        List<LocalDateTime> observations = new ArrayList<>();
        LocalPortfolio portfolio = new LocalPortfolio(Currency.EUR) {
            @Override public double getLastPaymentDate() { return 5.0 / 365; }
            @Override public RandomVariable getPairsInitialMargin(LocalDateTime date, ZeroRateModel model,
                    boolean pathwise, boolean moving) {
                observations.add(date);
                return new Scalar(10_000);
            }
        };
        var flat = simulation(FRIDAY, time -> new Scalar(1.0));
        for (int step : new int[] {1, 2, 7}) {
            observations.clear();
            RandomVariable cost = calculateMVA(portfolio, null, flat, FRIDAY, step, SPREAD, InitialMargin.PAIRS, true, true);
            assertEquals(-10_000 * Math.expm1(-SPREAD * 5 / 365), cost.getAverage(), 2E-12);
            assertEquals(step == 7 ? List.of(FRIDAY) : List.of(FRIDAY, FRIDAY.plusDays(3), FRIDAY.plusDays(4)),
                    observations);
        }
    }

    @Test
    public void undatedSimulationStartsAtZeroAndZeroSpreadRetainsTheBaseRate() throws Exception {
        var dates = List.of(FRIDAY, FRIDAY.plusDays(3));
        var undated = simulation(null, t -> new Scalar(Math.exp(0.03 * t)));
        assertEquals(-100 * Math.expm1(-0.03 * 3 / 365),
                integrate(dates, undated, 0.0, date -> new Scalar(100)).getAverage(), 2E-14);
        var later = simulation(FRIDAY.plusDays(3), t -> new Scalar(1));
        assertThrows(IllegalArgumentException.class, () -> integrate(dates, later, SPREAD, date -> new Scalar(1)));
    }

    @Test
    public void easterCarriesThursdayMarginThroughTuesdayAndKeepsFundingPathsPaired() throws Exception {
        LocalDateTime thursday = LocalDate.of(2024, 3, 28).atStartOfDay();
        List<LocalDateTime> dates = fundingDates(coupons(leg(thursday, thursday.plusDays(6))), thursday, 1);
        assertEquals(List.of(thursday, thursday.plusDays(5), thursday.plusDays(6)), dates);
        // Funding starts a day after the model reference. Both paths agree at time zero.
        var model = simulation(thursday.minusDays(1), t -> paths(Math.exp(0.01 * t), Math.exp(0.04 * t)));
        RandomVariable cost = integrate(dates, model, SPREAD, date ->
                date.equals(thursday) ? paths(10, 30) : paths(100, 25));
        for (int p = 0; p < 2; p++) {
            double rate = (p == 0 ? 0.01 : 0.04) + SPREAD;
            double first = Math.exp(-rate / 365) - Math.exp(-rate * 6 / 365);
            double second = Math.exp(-rate * 6 / 365) - Math.exp(-rate * 7 / 365);
            assertEquals((p == 0 ? 10 : 30) * first + (p == 0 ? 100 : 25) * second, cost.get(p), 5E-14);
        }
    }

    @Test
    public void seasonedLegsUseAbsolutePaymentsAndTheFinalStubIsNotRolledPastMaturity() {
        var portfolio = coupons(leg(FRIDAY.minusYears(1), FRIDAY.plusDays(3)), leg(FRIDAY, FRIDAY.plusDays(8)));
        assertEquals(List.of(FRIDAY, FRIDAY.plusDays(3), FRIDAY.plusDays(4), FRIDAY.plusDays(6), FRIDAY.plusDays(8)),
                fundingDates(portfolio, FRIDAY, 2));
        assertEquals(List.of(FRIDAY, FRIDAY.plusDays(8)), fundingDates(portfolio, FRIDAY, 8));
        assertEquals(List.of(FRIDAY), fundingDates(coupons(leg(FRIDAY.minusYears(1), FRIDAY)), FRIDAY, 1));
    }

    @Test
    public void interpolationRespectsKnotsAndRunsToTheExactFinalPayment() throws Exception {
        LocalDateTime monday = FRIDAY.plusDays(3);
        List<LocalDateTime> samples = new ArrayList<>();
        MarginProfile profile = interpolatedProfile(monday, monday.plusDays(11), 3, date -> {
            samples.add(date);
            return new Scalar(date.equals(monday.plusDays(2)) ? 90 : 30);
        });
        assertEquals(List.of(monday, monday.plusDays(2), monday.plusDays(4), monday.plusDays(8)), samples);
        assertEquals(90, profile.at(monday.plusDays(2)).getAverage(), 0.0);
        assertEquals(60, profile.at(monday.plusDays(3)).getAverage(), 1E-12);
        assertEquals(10, profile.at(monday.plusDays(10)).getAverage(), 1E-12);
        assertEquals(0, profile.at(monday.plusDays(11)).getAverage(), 0.0);
    }

    @Test
    public void denseInterpolationSamplesEachBusinessDayOnce() throws Exception {
        List<LocalDateTime> samples = new ArrayList<>();
        MarginProfile profile = interpolatedProfile(FRIDAY, FRIDAY.plusDays(5), 50, date -> {
            samples.add(date);
            return new Scalar(1);
        });
        assertEquals(List.of(FRIDAY, FRIDAY.plusDays(3), FRIDAY.plusDays(4)), samples);
        assertEquals(1, profile.at(FRIDAY).getAverage(), 0.0);
    }

    @Test
    public void emptyPortfolioCostsNothingAndInvalidInputsAreRejected() throws Exception {
        var empty = new LocalPortfolio(Currency.EUR);
        assertEquals(0, calculateMVA(empty, null, null, FRIDAY, 1, SPREAD, InitialMargin.BASE, true, true).getAverage(), 0);
        assertThrows(IllegalArgumentException.class, () -> fundingDates(empty, FRIDAY, 0));
        assertThrows(IllegalArgumentException.class, () -> fundingDates(empty, FRIDAY, -1));
        assertThrows(IllegalArgumentException.class, () -> fundingDates(empty, FRIDAY.plusHours(1), 1));
        assertThrows(IllegalArgumentException.class, () -> interpolatedProfile(FRIDAY, FRIDAY, -1, null));
        assertThrows(IllegalArgumentException.class, () -> integrate(List.of(FRIDAY), null, Double.NaN, null));
    }

    @Test
    public void allFourValuationsFundTheSameWeekendIntervalForAReceiverOnlySwap() throws Exception {
        var calendar = new BusinessdayCalendarExcludingTARGETHolidays();
        var history = new TreeMap<LocalDateTime, StochasticCurve>();
        for (LocalDateTime date = FRIDAY; history.size() < 2505; date = date.minusDays(1)) {
            if (calendar.isBusinessday(date.toLocalDate())) {
                StochasticCurve curve = new StochasticCurve();
                double rate = 0.02 + 0.001 * Math.sin(0.13 * history.size());
                curve.addRate(0.25, new Scalar(rate));
                curve.addRate(1.0, new Scalar(rate));
                history.put(date, curve);
            }
        }
        var model = new ZeroRateModel(new HistoricalZeroRateSource(history), calendar);
        var receiver = leg(FRIDAY, FRIDAY.plusDays(3));
        var swap = new LchSwap(Currency.EUR, CurveName.EUR_EURIBOR_3M, receiver, null);
        var portfolio = PortfolioFactory.getSwapPortfolio(swap).getLocalPortfolio(Currency.EUR);
        assertEquals(List.of(receiver), portfolio.getSwaps());
        assertEquals(3.0 / 365, swap.getLastPaymentDate(), 0.0);
        assertEquals(swap.getLastPaymentDate(), portfolio.getLastPaymentDate(), 0.0);
        List<Double> times = new ArrayList<>();
        var flat = simulation(FRIDAY, t -> {
            times.add(t);
            return new Scalar(1);
        });
        double im = portfolio.getPairsInitialMargin(FRIDAY, model, true, true).getAverage();
        assertTrue(im > 0);
        RandomVariable cost = calculateMVA(portfolio, model, flat, FRIDAY, 1, SPREAD, InitialMargin.PAIRS, true, true);
        assertEquals(-im * Math.expm1(-SPREAD * 3 / 365), cost.getAverage(), 1E-14);
        times.clear();
        MarginValuationAdjustment.getMVA(portfolio, model, flat, FRIDAY, 1, SPREAD, InitialMargin.PAIRS, true, true);
        MarginValuationAdjustment.getMVAWithTaylorPnL(portfolio, model, flat, FRIDAY, 1, SPREAD,
                Simulation.EXPECTED_SHORTFALL_4, true, true);
        MarginValuationAdjustment.getMVAWithFullRevaluation(portfolio, model, flat, FRIDAY, 1, SPREAD,
                Simulation.EXPECTED_SHORTFALL_4, true, true);
        MarginValuationAdjustment.getMVAWithInterpolation(portfolio, model, flat, FRIDAY, 0, 1, SPREAD,
                InitialMargin.BASE, true, true);
        double end = 3.0 / 365;
        assertEquals(List.of(0.0, end, 0.0, end, 0.0, end, 0.0, end), times);
    }

    private static LchSwapLeg leg(LocalDateTime start, LocalDateTime end) {
        LocalDate from = start.toLocalDate();
        LocalDate to = end.toLocalDate();
        var schedule = new ScheduleFromPeriods(from, new DayCountConvention_ACT_365(), new Period(from, to, from, to));
        return new LchSwapLeg(schedule, new LchNotionalFromConstant(1_000_000), null, 0.05, false, false);
    }

    private static LocalPortfolio coupons(LchSwapLeg... legs) {
        return new LocalPortfolio(Currency.EUR) {
            @Override public List<LchSwapLeg> getSwaps() { return List.of(legs); }
        };
    }

    private static RandomVariable paths(double first, double second) {
        return new RandomVariableFromDoubleArray(0.0, new double[] {first, second});
    }

    private static LIBORModelMonteCarloSimulationModel simulation(LocalDateTime reference,
            DoubleFunction<RandomVariable> numeraire) {
        return (LIBORModelMonteCarloSimulationModel) Proxy.newProxyInstance(
                MarginValuationAdjustmentTest.class.getClassLoader(), new Class<?>[] {LIBORModelMonteCarloSimulationModel.class},
                (proxy, method, args) -> {
                    switch (method.getName()) {
                    case "getReferenceDate": return reference;
                    case "getNumeraire": return numeraire.apply((double) args[0]);
                    default: throw new AssertionError(method);
                    }
                });
    }
}
