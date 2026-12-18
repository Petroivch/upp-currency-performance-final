package com.currencyparser.entities;

import java.util.Comparator;
import java.util.Locale;

public enum RateSort {
    DATE("rate_date", Comparator.comparing(CurrencyRate::date)),
    CODE("code", Comparator.comparing(CurrencyRate::code)),
    RATE("rate", Comparator.comparingDouble(CurrencyRate::rate)),
    CHANGE("day_change", Comparator.comparingDouble(CurrencyRate::change));

    private final String column;
    private final Comparator<CurrencyRate> comparator;

    RateSort(String column, Comparator<CurrencyRate> comparator) {
        this.column = column;
        this.comparator = comparator;
    }

    public String column() {
        return column;
    }

    public Comparator<CurrencyRate> comparator(boolean desc) {
        return (desc ? comparator.reversed() : comparator).thenComparing(CurrencyRate::id);
    }

    public static RateSort from(String value) {
        try {
            return valueOf(value.toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException ex) {
            return DATE;
        }
    }
}
