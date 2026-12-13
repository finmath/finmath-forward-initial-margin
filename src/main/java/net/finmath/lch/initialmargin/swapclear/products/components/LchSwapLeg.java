/*
 * (c) Copyright Christian P. Fries, Germany. Contact: email@christian-fries.de.
 *
 * Created on 28.02.2015
 */

package net.finmath.lch.initialmargin.swapclear.products.components;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collection;
import java.util.function.IntFunction;
import java.util.function.IntToDoubleFunction;

import net.finmath.lch.initialmargin.simulation.modeldata.StochasticCurve;
import net.finmath.lch.initialmargin.simulation.modeldata.ZeroRateModel;
import net.finmath.lch.initialmargin.swapclear.products.indices.LchAbstractIndex;
import net.finmath.lch.initialmargin.swapclear.products.indices.LchFixedCoupon;
import net.finmath.lch.initialmargin.swapclear.products.indices.LchLIBORIndex;
import net.finmath.lch.initialmargin.swapclear.products.indices.LchLinearCombinationIndex;
import net.finmath.exception.CalculationException;
import net.finmath.montecarlo.interestrate.TermStructureMonteCarloSimulationModel;
import net.finmath.montecarlo.interestrate.products.AbstractTermStructureMonteCarloProduct;
import net.finmath.montecarlo.interestrate.products.components.AbstractProductComponent;
import net.finmath.stochastic.RandomVariable;
import net.finmath.time.Schedule;

/**
 * @author Christian Fries
 *
 * @version 1.0
 */
public class LchSwapLeg extends AbstractTermStructureMonteCarloProduct {

    private final LchProductCollection              components;
    private final Schedule                          legSchedule;

    /**
     * Floating coupons with projection periods determined by the schedule. The fixing
     * sets the observation date, while the schedule supplies the forward endpoints
     * and the coupon accrual fraction independently. The forward must fix
     * on or before the period start.
     */
    public static LchSwapLeg createFloatingLeg(Schedule schedule, LchNotional notional,
            double spread, boolean isPayLeg) {
        IntFunction<LchAbstractIndex> indices = i -> {
            double start = schedule.getPeriodStart(i);
            if (schedule.getFixing(i) > start) {
                throw new IllegalArgumentException("Fixing after period start in period " + i);
            }
            return new LchLIBORIndex(start - schedule.getFixing(i), schedule.getPeriodEnd(i) - start);
        };
        return new LchSwapLeg(schedule, buildPeriods(schedule, i -> notional, indices, i -> spread,
                true, isPayLeg, false));
    }

    private LchSwapLeg(Schedule schedule, LchProductCollection components) {
        this.legSchedule = schedule;
        this.components = components;
    }

    /**
     * Create a leg with a caller-specified index (null for a fixed coupon).
     * @throws UnsupportedOperationException if the notional accrues between periods
     */
    public LchSwapLeg(Schedule legSchedule, LchNotional notional, LchAbstractIndex index, double spread,
            boolean couponFlow, boolean isPayLeg, boolean isNotionalExchanged, boolean isNotionalAccruing) {
        if (isNotionalAccruing) {
            throw new UnsupportedOperationException("Accruing notionals are not supported.");
        }
        this.legSchedule = legSchedule;
        components = buildPeriods(legSchedule, i -> notional, i -> index, i -> spread,
                couponFlow, isPayLeg, isNotionalExchanged);
    }

    /** Create a leg with a separate notional and spread for each period. */
    public LchSwapLeg(Schedule legSchedule, LchNotional[] notionals, LchAbstractIndex index, double[] spreads,
            boolean couponFlow, boolean isPayLeg, boolean isNotionalExchanged) {
        if (legSchedule.getNumberOfPeriods() != notionals.length || legSchedule.getNumberOfPeriods() != spreads.length) {
            throw new IllegalArgumentException("Supply one notional and spread per schedule period.");
        }
        this.legSchedule = legSchedule;
        components = buildPeriods(legSchedule, i -> notionals[i], i -> index, i -> spreads[i],
                couponFlow, isPayLeg, isNotionalExchanged);
    }

    public LchSwapLeg(Schedule legSchedule, LchNotional notional, LchAbstractIndex index, double spread,
            boolean isPayLeg, boolean isNotionalExchanged) {
        this(legSchedule, notional, index, spread, true, isPayLeg, isNotionalExchanged, false);
    }

    private static LchProductCollection buildPeriods(Schedule schedule, IntFunction<LchNotional> notionals,
            IntFunction<LchAbstractIndex> indices, IntToDoubleFunction spreads, boolean couponFlow,
            boolean isPayLeg, boolean isNotionalExchanged) {
        LocalDateTime reference = schedule.getReferenceDate() == null ? null : schedule.getReferenceDate().atStartOfDay();
        Collection<AbstractProductComponent> periods = new ArrayList<>();
        for (int i = 0; i < schedule.getNumberOfPeriods(); i++) {
            double accrual = schedule.getPeriodLength(i);
            if (accrual == 0.0) {
                continue;
            }
            LchAbstractIndex coupon = indices.apply(i);
            double spread = spreads.applyAsDouble(i);
            if (coupon == null) {
                coupon = new LchFixedCoupon(spread);
            } else if (spread != 0.0) {
                coupon = new LchLinearCombinationIndex(1, coupon, 1, new LchFixedCoupon(spread));
            }
            periods.add(new LchPeriod(reference, schedule.getPeriodStart(i), schedule.getPeriodEnd(i),
                    schedule.getFixing(i), schedule.getPayment(i), notionals.apply(i), coupon, accrual,
                    couponFlow, isNotionalExchanged, isPayLeg, false));
        }
        return new LchProductCollection(periods);
    }

    @Override
    public RandomVariable getValue(final double evaluationTime, final TermStructureMonteCarloSimulationModel model) throws CalculationException {
        return components.getValue(evaluationTime, model);
    }

    // Swap value under the zero rate model with separate models for forward rates and discount factors
    public RandomVariable getValue(final LocalDateTime evaluationDate, final ZeroRateModel forwardCurveModel, final StochasticCurve forwardCurveShifts, final ZeroRateModel discountCurveModel, final StochasticCurve discountCurveShifts, Integer pathOrState) throws CalculationException {
        return components.getValue(evaluationDate, legSchedule.getReferenceDate().atStartOfDay(), forwardCurveModel, forwardCurveShifts, discountCurveModel, discountCurveShifts, pathOrState);
    }

    // Swap value for single curve setup
    public RandomVariable getValue(final LocalDateTime evaluationDate, final ZeroRateModel zeroRateModel, final StochasticCurve curveShifts, Integer pathOrState) throws CalculationException {
        return components.getValue(evaluationDate, legSchedule.getReferenceDate().atStartOfDay(), zeroRateModel, curveShifts, zeroRateModel, curveShifts, pathOrState);
    }

    // Return components
    public LchProductCollection getComponents() {
        return components;
    }

    // Reference date of swap leg schedule
    public LocalDateTime getReferenceDate() {
        return legSchedule.getReferenceDate().atStartOfDay();
    }

    // Last payment date of the swap
    public double getLastPaymentDate() {
        return legSchedule.getPayment(legSchedule.getNumberOfPeriods() - 1);
    }

    // Leg schedule of the swap
    public Schedule getSchedule() {
        return legSchedule;
    }

}
