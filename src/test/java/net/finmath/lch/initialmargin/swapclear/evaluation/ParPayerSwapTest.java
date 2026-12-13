package net.finmath.lch.initialmargin.swapclear.evaluation;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import java.time.LocalDate;
import java.util.Map;
import java.util.TreeMap;

import org.junit.Test;

import net.finmath.lch.initialmargin.simulation.modeldata.HistoricalZeroRateSource;
import net.finmath.lch.initialmargin.simulation.modeldata.StochasticCurve;
import net.finmath.lch.initialmargin.simulation.modeldata.ZeroRateModel;
import net.finmath.lch.initialmargin.swapclear.products.LchSwap;
import net.finmath.stochastic.Scalar;
import net.finmath.time.Schedule;
import net.finmath.time.businessdaycalendar.BusinessdayCalendarExcludingTARGETHolidays;

public class ParPayerSwapTest {
    @Test
    public void swapIsFairOnTheSuppliedDatedCurve() throws Exception {
        LocalDate date = LocalDate.of(2025, 11, 6);
        StochasticCurve curve = new StochasticCurve();
        curve.addRate(0.25, new Scalar(0.02));
        curve.addRate(10.0, new Scalar(0.03));
        ZeroRateModel model = new ZeroRateModel(new HistoricalZeroRateSource(new TreeMap<>(Map.of(date.atStartOfDay(), curve))),
                new BusinessdayCalendarExcludingTARGETHolidays());
        LchSwap swap = PortfolioFactory.create10YParPayerSwap(model);
        assertEquals(date, swap.getLegPayer().getSchedule().getReferenceDate());
        assertEquals(40, swap.getLegPayer().getSchedule().getNumberOfPeriods());
        assertTrue(swap.getLegPayer().getValue(date.atStartOfDay(), model, null, null).getAverage() < 0.0);
        assertEquals(0.0, swap.getValue(date.atStartOfDay(), model, null, model, null, null).getAverage(), 1E-10);

        // A par check alone cannot detect an incorrect forward used on both sides of the par calculation.
        Schedule schedule = swap.getLegReceiver().getSchedule();
        assertEquals(0.0, schedule.getFixing(0), 0.0);
        assertEquals(4.0 / 365, schedule.getPeriodStart(0), 1E-14);
        double expected = 0.0;
        for (int i = 0; i < schedule.getNumberOfPeriods(); i++) {
            double start = schedule.getPeriodStart(i);
            double end = schedule.getPeriodEnd(i);
            double dfStart = model.getDiscountFactor(date.atStartOfDay(), start, null, null).getAverage();
            double dfEnd = model.getDiscountFactor(date.atStartOfDay(), end, null, null).getAverage();
            double dfPayment = model.getDiscountFactor(date.atStartOfDay(), schedule.getPayment(i), null, null).getAverage();
            double forward = (dfStart / dfEnd - 1.0) / (end - start);
            expected += 10_000 * schedule.getPeriodLength(i) * forward * dfPayment;
        }
        assertEquals(expected, swap.getLegReceiver().getValue(date.atStartOfDay(), model, null, null).getAverage(), 1E-8);
    }
}
