package net.finmath.lch.initialmargin.swapclear.evaluation;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

import java.time.LocalDateTime;

import org.junit.Test;

import net.finmath.lch.initialmargin.swapclear.aggregationscheme.SchemeStorage.Currency;
import net.finmath.lch.initialmargin.swapclear.products.LchSwap;
import net.finmath.lch.initialmargin.swapclear.products.LocalPortfolio;
import net.finmath.time.FloatingpointDate;
import net.finmath.time.Schedule;
import net.finmath.time.TimeDiscretization;

public class InitialMarginPlotsTest {

    @Test
    public void fractionalPlotTimeUsesPrecedingDailyObservation() {
        LocalDateTime reference = LocalDateTime.of(2024, 2, 5, 0, 0);
        LocalDateTime observation = InitialMarginPlots.getObservationDate(reference, 0.125);
        assertEquals(LocalDateTime.of(2024, 3, 21, 0, 0), observation);
        assertTrue(FloatingpointDate.getFloatingPointDateFromDate(reference, observation) <= 0.125);
    }

    @Test
    public void weekendAndTargetHolidaysUsePreviousBusinessDayAtMidnight() {
        LocalDateTime reference = LocalDateTime.of(2024, 3, 1, 0, 0);
        for (LocalDateTime date : new LocalDateTime[] {
                LocalDateTime.of(2024, 3, 29, 15, 0),
                LocalDateTime.of(2024, 3, 30, 12, 0),
                LocalDateTime.of(2024, 4, 1, 18, 0) }) {
            double time = FloatingpointDate.getFloatingPointDateFromDate(reference, date);
            assertEquals(LocalDateTime.of(2024, 3, 28, 0, 0), InitialMarginPlots.getObservationDate(reference, time));
        }
    }

    @Test
    public void seasonedPortfolioEndsAtTheLastPaymentWithAShortFinalStep() {
        LchSwap swap = PortfolioFactory.create10YPayerSwap();
        LocalPortfolio portfolio = PortfolioFactory.getSwapPortfolio(swap, PortfolioFactory.create5YReceiverSwap())
                .getLocalPortfolio(Currency.EUR);
        Schedule schedule = swap.getLegPayer().getSchedule();
        LocalDateTime maturity = schedule.getPeriod(schedule.getNumberOfPeriods() - 1).getPayment().atStartOfDay();
        LocalDateTime reference = maturity.minusDays(8);
        TimeDiscretization times = InitialMarginPlots.plotTimes(reference, portfolio, 5.0 / 365.0);
        assertEquals(3, times.getNumberOfTimes());
        assertEquals(0.0, times.getTime(0), 0.0);
        assertEquals(5.0 / 365.0, times.getTime(1), 1E-12);
        assertEquals(8.0 / 365.0, times.getLastTime(), 1E-12);
        assertThrows(IllegalArgumentException.class, () -> InitialMarginPlots.plotTimes(maturity, portfolio, 1.0));
        assertThrows(IllegalArgumentException.class, () -> InitialMarginPlots.plotTimes(reference, portfolio, 0.0));
    }
}
