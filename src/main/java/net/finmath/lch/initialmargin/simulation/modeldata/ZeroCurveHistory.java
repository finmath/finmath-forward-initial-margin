package net.finmath.lch.initialmargin.simulation.modeldata;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.NavigableMap;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;

import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.CellType;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.ss.usermodel.WorkbookFactory;
import org.apache.poi.xssf.usermodel.XSSFCell;

import net.finmath.exception.CalculationException;
import net.finmath.stochastic.Scalar;

/**
 * Used for transforming Excel-based input data (double) to stochastic curves (Scalar).
 * The first column holds tenors in years. Each subsequent column holds one Excel date in the first row
 * and continuously compounded zero rates in decimal units below it. The importer sorts dates.
 * Excel dates are interpreted as local calendar dates and normalized to midnight,
 * independently of the machine's time zone. Duplicate days or tenors are rejected.
 *
 * @author Raphael Prandtl
 *
 */
public class ZeroCurveHistory {

    private final String                    inputDataFilePath;

    public ZeroCurveHistory(final String inputDataFilePath) throws CalculationException {
        this.inputDataFilePath = Objects.requireNonNull(inputDataFilePath, "inputDataFilePath");
    }

    /**
     * Transforms the input data to a time series of StochasticCurve.
     * The historical data is of course not stochastic, the RandomVariable type is chosen to create a seamless transition of historical rates and model generated rates.
     * @return The historical curve time series
     * @throws CalculationException
     */
    public NavigableMap<LocalDateTime, StochasticCurve> buildZeroCurveHistory() throws CalculationException {
        NavigableMap<LocalDateTime, StochasticCurve> zeroCurves = new TreeMap<>();
        try (FileInputStream fileInput = new FileInputStream(new File(inputDataFilePath));
                Workbook workbook = WorkbookFactory.create(fileInput)) {

            Sheet sheet = workbook.getSheetAt(0);
            ArrayList<LocalDateTime> dates = getDays(sheet);
            Set<Double> maturities = new HashSet<>();
            if (sheet.getLastRowNum() < 1) {
                throw new IllegalArgumentException("The history contains no zero-rate rows.");
            }
            // first row contains the date, following rows contain the rate series
            for (int rowIndex = 1; rowIndex <= sheet.getLastRowNum(); rowIndex++) {
                Row rateSeries = sheet.getRow(rowIndex);
                double maturity = getNumericValue(rateSeries, 0);
                if (maturity < 0.0) {
                    throw new IllegalArgumentException("Historical tenor must be nonnegative in row " + (rowIndex + 1));
                }
                maturity = maturity == 0.0 ? 0.0 : maturity;
                if (!maturities.add(maturity)) {
                    throw new IllegalArgumentException("Duplicate historical tenor: " + maturity);
                }
                addRatesToCurves(zeroCurves, maturity, rateSeries, dates);
            }

        } catch (IOException | RuntimeException e) {
            throw new CalculationException("Failed to build rate data from input file.", e);
        }
        return zeroCurves;
    }

    private void addRatesToCurves(NavigableMap<LocalDateTime, StochasticCurve> zeroCurves, double maturity, Row rateSeries, ArrayList<LocalDateTime> dates) {
        for (int dayIndex = 0; dayIndex < dates.size(); dayIndex++) {
            double rate = getNumericValue(rateSeries, dayIndex + 1);
            zeroCurves.computeIfAbsent(dates.get(dayIndex), k -> new StochasticCurve()).addRate(maturity, new Scalar(rate));
        }
    }

    public ArrayList<LocalDateTime> getDays(Sheet sheet) {
        ArrayList<LocalDateTime> dates = new ArrayList<>();
        Set<LocalDateTime> uniqueDates = new HashSet<>();
        Row dateRow = sheet.getRow(0);
        if (dateRow == null || dateRow.getLastCellNum() < 2) {
            throw new IllegalArgumentException("The history contains no observation dates.");
        }
        // first column contains header
        for (int colIndex = 1; colIndex < dateRow.getLastCellNum(); colIndex++) {
            LocalDateTime cellDate = getNumericCell(dateRow, colIndex).getLocalDateTimeCellValue();
            if (cellDate == null) {
                throw new IllegalArgumentException("Missing historical date in column " + (colIndex + 1));
            }
            LocalDateTime localDate = cellDate.toLocalDate().atStartOfDay();
            if (!uniqueDates.add(localDate)) {
                throw new IllegalArgumentException("Duplicate historical observation day: " + localDate.toLocalDate());
            }
            dates.add(localDate);
        }
        return dates;
    }

    private static Cell getNumericCell(Row row, int columnIndex) {
        Cell cell = row == null ? null : row.getCell(columnIndex);
        if (cell == null) {
            throw new IllegalArgumentException("Missing historical numeric value in column " + (columnIndex + 1));
        }
        CellType type = cell.getCellType();
        if (type == CellType.FORMULA) {
            // POI reports a missing or empty XLSX formula result as numeric zero.
            if (cell instanceof XSSFCell) {
                String cachedValue = ((XSSFCell) cell).getRawValue();
                if (cachedValue == null || cachedValue.isBlank()) {
                    throw new IllegalArgumentException("Missing cached formula result at " + cell.getAddress());
                }
            }
            type = cell.getCachedFormulaResultType();
        }
        if (type != CellType.NUMERIC) {
            throw new IllegalArgumentException("Historical value must be numeric in row " + (row.getRowNum() + 1) + ", column " + (columnIndex + 1));
        }
        return cell;
    }

    private double getNumericValue(Row row, int columnIndex) {
        double value = getNumericCell(row, columnIndex).getNumericCellValue();
        if (!Double.isFinite(value)) {
            throw new IllegalArgumentException("Historical numeric value must be finite in row " + (row.getRowNum() + 1) + ", column " + (columnIndex + 1));
        }
        return value;
    }

}
