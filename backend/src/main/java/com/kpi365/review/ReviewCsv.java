package com.kpi365.review;

import com.kpi365.common.ApiException;
import org.apache.commons.csv.CSVFormat;
import org.apache.commons.csv.CSVParser;
import org.apache.commons.csv.CSVRecord;

import java.io.IOException;
import java.io.StringReader;
import java.nio.charset.StandardCharsets;
import java.util.*;

/** Reads the target and actuals uploads, with the same rules and error shape as the employee import. */
final class ReviewCsv {

    static final int MAX_ROWS = 5000;

    record Row(int number, Map<String, String> values) {
        String get(String column) {
            String v = values.get(column);
            return v == null || v.isBlank() ? null : v.trim();
        }
    }

    private ReviewCsv() {}

    static List<Row> read(byte[] body, List<String> required) {
        String text = body == null ? "" : new String(body, StandardCharsets.UTF_8);
        if (text.startsWith("﻿")) text = text.substring(1);
        CSVFormat format = CSVFormat.DEFAULT.builder()
                .setHeader().setSkipHeaderRecord(true)
                .setIgnoreHeaderCase(true).setIgnoreEmptyLines(true).setTrim(true)
                .setAllowMissingColumnNames(true)
                .build();
        try (CSVParser parser = CSVParser.parse(new StringReader(text), format)) {
            Map<String, String> headerByLower = new HashMap<>();
            parser.getHeaderNames().forEach(h -> headerByLower.put(h.trim().toLowerCase(Locale.ROOT), h));
            List<String> missing = required.stream().filter(c -> !headerByLower.containsKey(c)).toList();
            if (!missing.isEmpty()) {
                throw new ApiException(422, "CSV_HEADER", "Missing required column(s): " + String.join(", ", missing)
                        + ". Expected: " + String.join(", ", required));
            }
            List<Row> rows = new ArrayList<>();
            for (CSVRecord r : parser.getRecords()) {
                Map<String, String> values = new HashMap<>();
                for (String col : required) {
                    String h = headerByLower.get(col);
                    values.put(col, r.isMapped(h) && r.isSet(h) ? r.get(h) : null);
                }
                if (values.values().stream().allMatch(v -> v == null || v.isBlank())) continue;
                rows.add(new Row((int) r.getRecordNumber() + 1, values));
            }
            if (rows.size() > MAX_ROWS) {
                throw new ApiException(422, "CSV_TOO_LARGE", "A file can have at most " + MAX_ROWS + " rows");
            }
            return rows;
        } catch (IOException | IllegalArgumentException | IllegalStateException e) {
            throw new ApiException(422, "CSV_HEADER", "Could not read the file as CSV: " + e.getMessage());
        }
    }

    static Map<String, Object> error(int row, String column, String message) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("row", row);
        m.put("column", column);
        m.put("message", message);
        return m;
    }

    static ApiException invalid(List<Map<String, Object>> errors) {
        errors.sort(Comparator.comparingInt(e -> (Integer) e.get("row")));
        return new ApiException(422, "CSV_INVALID", "The file has " + errors.size() + " problem(s); nothing was saved",
                new ArrayList<>(errors));
    }
}
