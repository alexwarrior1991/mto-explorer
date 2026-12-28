package com.alejandro.mtoexplorer.service.model;

import com.alejandro.mtoexplorer.repository.projection.ValueCount;

import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * Un recuento repartido por los valores de un campo, de más a menos. {@code total} son las filas. Una con
 * varios códigos ({@code S/A|A/S}) cuenta en cada uno, así que la suma de los valores puede pasar del total.
 */
public record Breakdown(long total, List<ValueCount> values) {

    private static final Pattern SEPARATOR = Pattern.compile(Pattern.quote(ValueCount.SEPARATOR));

    /** @param cells cuántas filas hay de cada celda, tal como está escrita */
    public static Breakdown of(List<ValueCount> cells) {
        List<ValueCount> values = cells.stream()
                .flatMap(cell -> Arrays.stream(SEPARATOR.split(cell.value())).distinct()
                        .map(code -> new ValueCount(code, cell.count())))
                .collect(Collectors.groupingBy(ValueCount::value, Collectors.summingLong(ValueCount::count)))
                .entrySet().stream()
                .map(e -> new ValueCount(e.getKey(), e.getValue()))
                .sorted(Comparator.comparingLong(ValueCount::count).reversed().thenComparing(ValueCount::value))
                .toList();
        return new Breakdown(cells.stream().mapToLong(ValueCount::count).sum(), values);
    }
}
