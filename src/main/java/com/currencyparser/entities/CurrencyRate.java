package com.currencyparser.entities;

import java.time.LocalDate;
import java.util.Comparator;

public record CurrencyRate(Long id, String code, String name, double rate, double change, LocalDate date) {
    public CurrencyRate(String code, String name, double rate, double change, LocalDate date) {
        this(null, code, name, rate, change, date);
    }

    public static Comparator<CurrencyRate> sourceOrder() {
        return Comparator.comparingInt(rate -> Currencies.CODES.indexOf(rate.code()));
    }
}
