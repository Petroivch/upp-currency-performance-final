package com.currencyparser.fixtures;

import com.currencyparser.entities.Currencies;
import com.currencyparser.entities.CurrencyRate;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

public final class FixtureData {
    private static final String[] NAMES = {
            "Доллар США", "Евро", "Китайский юань", "Фунт стерлингов", "Японская иена"
    };
    private static final int[] NOMINALS = {1, 1, 1, 1, 100};
    private static final double[] RATES = {92.45, 99.22, 12.73, 116.90, 0.62};

    private FixtureData() {
    }

    public static List<CurrencyRate> rates(LocalDate date) {
        List<CurrencyRate> rates = new ArrayList<>(Currencies.CODES.size());
        for (int i = 0; i < Currencies.CODES.size(); i++) {
            double prev = unitRate(date.minusDays(1), i);
            double rate = unitRate(date, i);
            rates.add(new CurrencyRate(Currencies.CODES.get(i), NAMES[i], round(rate), round(rate - prev), date));
        }
        return rates;
    }

    public static Map<String, Object> archive(LocalDate date, int otherCurrencies) {
        Map<String, Object> valute = new LinkedHashMap<>();
        for (int i = 0; i < otherCurrencies; i++) {
            String code = String.format(java.util.Locale.ROOT, "%c%c%c",
                    'A' + i / 676, 'A' + i / 26 % 26, 'A' + i % 26);
            if (!Currencies.CODES.contains(code)) {
                valute.put(code, row(code, "Synthetic " + code, 1, 14.37 + i, 14.25 + i));
            }
        }
        for (int i = 0; i < Currencies.CODES.size(); i++) {
            String code = Currencies.CODES.get(i);
            valute.put(code, row(code, NAMES[i], NOMINALS[i], round(unitRate(date, i) * NOMINALS[i]),
                    round(unitRate(date.minusDays(1), i) * NOMINALS[i])));
        }
        return Map.of("Date", date.toString(), "PreviousDate", date.minusDays(1).toString(), "Valute", valute);
    }

    private static Map<String, Object> row(String code, String name, int nominal, double value, double previous) {
        return Map.of("ID", code, "CharCode", code, "Name", name, "Nominal", nominal,
                "Value", value, "Previous", previous);
    }

    private static double unitRate(LocalDate date, int index) {
        int shift = (int) Math.floorMod(date.toEpochDay() * (index + 7), 91);
        return RATES[index] + shift * (index == 4 ? 0.0001 : 0.0007);
    }

    private static double round(double value) {
        return Math.round(value * 10_000) / 10_000.0;
    }
}
