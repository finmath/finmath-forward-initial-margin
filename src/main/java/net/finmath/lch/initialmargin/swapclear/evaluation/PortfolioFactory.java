package net.finmath.lch.initialmargin.swapclear.evaluation;

import java.time.LocalDate;
import java.time.LocalDateTime;

import net.finmath.exception.CalculationException;
import net.finmath.lch.initialmargin.simulation.modeldata.ZeroRateModel;
import net.finmath.lch.initialmargin.swapclear.aggregationscheme.SchemeStorage;
import net.finmath.lch.initialmargin.swapclear.aggregationscheme.SchemeStorage.Currency;
import net.finmath.lch.initialmargin.swapclear.aggregationscheme.SchemeStorage.CurveName;
import net.finmath.lch.initialmargin.swapclear.libormodels.ModelFactory;
import net.finmath.lch.initialmargin.swapclear.products.GlobalPortfolio;
import net.finmath.lch.initialmargin.swapclear.products.LchSwap;
import net.finmath.lch.initialmargin.swapclear.products.components.LchNotionalFromConstant;
import net.finmath.lch.initialmargin.swapclear.products.indices.LchLIBORIndex;
import net.finmath.time.Schedule;
import net.finmath.time.ScheduleGenerator;

/** Example EUR swaps with a synthetic 2% fixed coupon across all maturities. */
public final class PortfolioFactory {
    private static final LocalDate EXAMPLE_DATE = ModelFactory.REFERENCE_DATE.toLocalDate();
    private static final double EXAMPLE_COUPON = 0.02;

    private enum FixedLeg { PAY, RECEIVE }

    private PortfolioFactory() {
    }

    public static GlobalPortfolio getSwapPortfolio(LchSwap... swaps) {
        GlobalPortfolio portfolio = new GlobalPortfolio();
        for (LchSwap swap : swaps) {
            portfolio.addSwap(swap);
        }
        return portfolio;
    }

    public static LchSwap create5YPayerSwap() {
        return createSwap(EXAMPLE_DATE, "5Y", FixedLeg.PAY, 1.0, EXAMPLE_COUPON);
    }

    public static LchSwap create5YReceiverSwap() {
        return createSwap(EXAMPLE_DATE, "5Y", FixedLeg.RECEIVE, 1.0, EXAMPLE_COUPON);
    }

    public static LchSwap create10YPayerSwap() {
        return create10YPayerSwap(EXAMPLE_DATE, EXAMPLE_COUPON);
    }

    public static LchSwap create10YReceiverSwap() {
        return createSwap(EXAMPLE_DATE, "10Y", FixedLeg.RECEIVE, 1.0, EXAMPLE_COUPON);
    }

    public static LchSwap create15YPayerSwap() {
        return createSwap(EXAMPLE_DATE, "15Y", FixedLeg.PAY, 1.0, EXAMPLE_COUPON);
    }

    public static LchSwap create15YReceiverSwap() {
        return createSwap(EXAMPLE_DATE, "15Y", FixedLeg.RECEIVE, 1.0, EXAMPLE_COUPON);
    }

    public static LchSwap create20YPayerSwap() {
        return createSwap(EXAMPLE_DATE, "20Y", FixedLeg.PAY, 1.0, EXAMPLE_COUPON);
    }

    public static LchSwap create20YReceiverSwap() {
        return createSwap(EXAMPLE_DATE, "20Y", FixedLeg.RECEIVE, 1.0, EXAMPLE_COUPON);
    }

    /** Strike the 10Y payer at par on the supplied model's reference date. */
    public static LchSwap create10YParPayerSwap(ZeroRateModel model) throws CalculationException {
        LocalDateTime asOf = model.getReferenceDate();
        LchSwap unitCouponSwap = create10YPayerSwap(asOf.toLocalDate(), 1.0);
        double floatingValue = unitCouponSwap.getLegReceiver().getValue(asOf, model, null, null).getAverage();
        double annuity = -unitCouponSwap.getLegPayer().getValue(asOf, model, null, null).getAverage();
        if (!Double.isFinite(floatingValue) || !Double.isFinite(annuity) || annuity <= 0.0) {
            throw new CalculationException("Cannot determine the par coupon on the initial PAIRS curve.");
        }
        return create10YPayerSwap(asOf.toLocalDate(), floatingValue / annuity);
    }

    private static LchSwap create10YPayerSwap(LocalDate referenceDate, double coupon) {
        // The 10Y payer uses EUR 10,000. The other example swaps use unit notionals.
        return createSwap(referenceDate, "10Y", FixedLeg.PAY, 10_000.0, coupon);
    }

    private static LchSwap createSwap(LocalDate referenceDate, String maturity, FixedLeg fixedLeg,
            double notional, double coupon) {
        Schedule schedule = ScheduleGenerator.createScheduleFromConventions(referenceDate, 2, "0D", maturity,
                "quarterly", "30/360", "first", "following", SchemeStorage.getLocalCalendar(Currency.EUR), -2, 0);
        LchNotionalFromConstant amount = new LchNotionalFromConstant(notional);
        LchLIBORIndex floating = new LchLIBORIndex(0.0, 0.25);
        if (fixedLeg == FixedLeg.PAY) {
            return new LchSwap(Currency.EUR, CurveName.EUR_EURIBOR_3M, amount,
                    schedule, floating, 0.0, schedule, null, coupon);
        }
        return new LchSwap(Currency.EUR, CurveName.EUR_EURIBOR_3M, amount,
                schedule, null, coupon, schedule, floating, 0.0);
    }
}
