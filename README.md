# finmath-forward-initial-margin

This Java library uses finmath to estimate initial margin (IM) over the life of a portfolio and the cost of funding that margin (MVA).

The [PAIRS implementation](src/main/java/net/finmath/lch/initialmargin) covers EUR interest rate swaps. It uses analytical zero-rate sensitivities, historical scenarios and full revaluation of selected scenarios. The repository also contains separate [SIMM and regression implementations](src/main/java/net/finmath/initialmargin). The PAIRS calculation runs independently of automatic differentiation.

## Build and test

The project targets Java 11. Use Maven and a compatible JDK, such as JDK 21.

```sh
mvn test
mvn "-Dtest=net.finmath.lch.**.*Test" test
```

The second command runs just the PAIRS tests. They generate synthetic curves, workbooks and model parameters locally. No market data is needed to run them.

## Run the swap evaluation

Run [MarginValuationAdjustment](src/main/java/net/finmath/lch/initialmargin/swapclear/evaluation/MarginValuationAdjustment.java) from your IDE with the Maven dependencies on the classpath. Pass paths to your own files as program arguments.

| Program arguments | Calculation |
| --- | --- |
| `history.xlsx` | Inception PAIRS IM for a 10-year EUR 10,000 payer swap struck at par on the latest curve |
| `history.xlsx model.local.properties` | Inception IM and the Monte Carlo estimate of MVA through the last payment |

**Keep the workbook and calibrated model parameters outside the checkout.** Neither file is distributed with the PAIRS implementation. The filenames above are placeholders. Quote paths containing spaces.

### Historical EUR 3M zero curves

[ZeroCurveHistory](src/main/java/net/finmath/lch/initialmargin/simulation/modeldata/ZeroCurveHistory.java) reads the first sheet of an Excel workbook.

| Cells | Required contents |
| --- | --- |
| A1 | Ignored |
| B1 onward | One Excel date per column, with no duplicate days. The latest date is the valuation date. |
| A2 downward | One distinct positive tenor in years per row. Supply at least two tenors. |
| B2 onward | A complete rectangle of continuously compounded zero rates in decimal units. Use numeric cells or formulas with cached numeric values. |

Recalculate and save the workbook before importing formulas. The reader rejects missing or empty formula results in dates, tenors and rates. A cached numeric zero is a valid rate.

Supply at least 2,505 consecutive weekday observations for 2,500 overlapping five-observation changes. Include weekdays that are TARGET holidays. Use a TARGET business day as the valuation date. The risk grid extends from overnight to 60 years.

The floor uses the available stress returns ending from 2008-01-01 through 2010-06-30, inclusive. For full coverage, start at least five observations before that window and provide an unbroken history through valuation. A shorter history can give a partial or empty stress sample.

### Local model parameters for MVA

Supply a UTF-8 Java properties file with one `key=value` pair per line. [ModelFactory](src/main/java/net/finmath/lch/initialmargin/swapclear/libormodels/ModelFactory.java) builds the initial curve from the final workbook observation.

| Key | Required value |
| --- | --- |
| `referenceDate` | Valuation date in `YYYY-MM-DD` format, matching the workbook |
| `volatility` | One constant or 48 comma-separated parameters for the piecewise-constant volatility model |
| `displacement` | Blending parameter for finmath's `BlendedLocalVolatilityModel` |

For the 48 parameters, iterate over simulation time first and time to maturity second. Both axes use the year buckets `0, 1, 2, 5, 10, 20, 30, 40`. Include only pairs whose sum is at most 40 years. For longer maturities the model repeats the last parameter in each row.

## Calculation and scope

[PairsInitialMargin](src/main/java/net/finmath/lch/initialmargin/swapclear/aggregationscheme/PairsInitialMargin.java) uses one EUR 3M curve for projection and discounting. The baseline covers constant-notional swaps with fixed and floating coupons. It excludes clearing-house add-ons.

The example swaps project each floating rate over the scheduled accrual dates using ACT/365 times. The fixing date determines when the rate becomes known. Both legs use the scheduled 30/360 fraction for coupon amounts. Receiver-only swaps are supported. Requesting an accruing notional raises an exception.

1. Form the base sample from the latest 2,500 five-observation rate changes with EWMA volatility scaling. For the floor, combine the latest 2,500 unscaled changes with the available stress observations, counting each date once.
2. On each path, rank scenarios in each sample using delta and the full gamma matrix on 37 tenors. Fully revalue the 20 worst candidates and rank them again. The initial screening is an approximation and can miss losses outside the shortlist.
3. Compute base IM as the mean of the six largest revalued losses and the floor as the thirteenth largest. PAIRS IM is the maximum of zero, base IM and the floor.

For each path, the initial EWMA variance is the larger of the sample variance of the first 60 changes and $(1-0.992)r_1^2$, where $r_1$ is the first change. This bounds the first standardized shock for nearly constant returns. The recursion starts with the second change.

The example projects rolling IM daily with a one-factor spot LIBOR market model, 100 paths and a 50 bp annual funding spread. The model factory adds LIBOR fixing times up to the last requested observation, including on custom grids. A ten-year daily run is computationally intensive.

For each funding interval, the example uses the IM at the start of the interval and the change in the inverse funding numeraire on the same path. It averages only after accumulating the pathwise costs.

$$
D_f(t) = e^{-s t}/N(t), \qquad
\mathrm{MVA} = \mathbb{E}\left[\sum_i \mathrm{IM}(t_i)\left(D_f(t_i)-D_f(t_{i+1})\right)\right].
$$

Here $N$ is the spot numeraire and $s$ is the annual spread in decimal units. The factory scales all paths at each date by the same factor so that the sample mean of $1/N(t)$ matches the supplied discount factor $P(0,t)$ even between quarterly dates. This convention includes the base rate. Times use ACT/365. Interior dates roll forward on the TARGET calendar, and the final interval ends exactly at the last payment.
