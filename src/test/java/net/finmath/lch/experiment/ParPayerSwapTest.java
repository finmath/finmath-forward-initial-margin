package net.finmath.lch.experiment;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import java.time.LocalDate;
import java.util.Map;
import java.util.TreeMap;

import org.junit.Test;

import net.finmath.lch.initialmargin.simulation.modeldata.HistoricalZeroRateSource;
import net.finmath.lch.initialmargin.simulation.modeldata.StochasticCurve;
import net.finmath.lch.initialmargin.simulation.modeldata.ZeroRateModel;
import net.finmath.lch.initialmargin.swapclear.evaluation.PortfolioFactory;
import net.finmath.lch.initialmargin.swapclear.products.LchSwap;
import net.finmath.stochastic.Scalar;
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
    }
}
