package com.currencyparser.services;

import com.currencyparser.entities.Currencies;
import com.currencyparser.entities.CurrencyRate;
import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.core.JsonToken;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

public class CbrRateParser {
    private final ObjectMapper mapper;

    public CbrRateParser(ObjectMapper mapper) {
        this.mapper = mapper;
    }

    public List<CurrencyRate> parseTree(byte[] bytes, LocalDate date) throws IOException {
        JsonNode root = mapper.reader().with(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
                .readTree(new String(bytes, StandardCharsets.UTF_8));
        JsonNode valute = root.path("Valute");
        if (!valute.isObject()) {
            throw new IOException("Missing Valute object");
        }
        List<CurrencyRate> rates = new ArrayList<>(Currencies.CODES.size());
        for (String code : Currencies.CODES) {
            JsonNode item = valute.get(code);
            if (item != null) {
                rates.add(rate(code, item.path("Name").textValue(), item.path("Nominal").asDouble(Double.NaN),
                        item.path("Value").asDouble(Double.NaN), item.path("Previous").asDouble(Double.NaN), date));
            }
        }
        return rates;
    }

    public List<CurrencyRate> parseStream(byte[] bytes, LocalDate date) throws IOException {
        List<CurrencyRate> rates = new ArrayList<>(Currencies.CODES.size());
        boolean found = false;
        try (JsonParser parser = mapper.getFactory().createParser(bytes)) {
            require(parser.nextToken(), JsonToken.START_OBJECT);
            while (parser.nextToken() != JsonToken.END_OBJECT) {
                require(parser.currentToken(), JsonToken.FIELD_NAME);
                String field = parser.currentName();
                parser.nextToken();
                if (field.equals("Valute")) {
                    if (found) {
                        throw new IOException("Duplicate Valute object");
                    }
                    readCurrencies(parser, date, rates);
                    found = true;
                } else {
                    parser.skipChildren();
                }
            }
            if (!found || parser.nextToken() != null) {
                throw new IOException("Invalid Valute document");
            }
        }
        rates.sort(CurrencyRate.sourceOrder());
        return rates;
    }

    private void readCurrencies(JsonParser parser, LocalDate date, List<CurrencyRate> rates) throws IOException {
        require(parser.currentToken(), JsonToken.START_OBJECT);
        while (parser.nextToken() != JsonToken.END_OBJECT) {
            require(parser.currentToken(), JsonToken.FIELD_NAME);
            String code = parser.currentName();
            parser.nextToken();
            if (Currencies.CODES.contains(code)) {
                rates.add(readRate(parser, code, date));
            } else {
                parser.skipChildren();
            }
        }
    }

    private CurrencyRate readRate(JsonParser parser, String code, LocalDate date) throws IOException {
        require(parser.currentToken(), JsonToken.START_OBJECT);
        String name = null;
        double nominal = Double.NaN;
        double value = Double.NaN;
        double previous = Double.NaN;
        while (parser.nextToken() != JsonToken.END_OBJECT) {
            require(parser.currentToken(), JsonToken.FIELD_NAME);
            String field = parser.currentName();
            parser.nextToken();
            switch (field) {
                case "Name" -> name = parser.getValueAsString(null);
                case "Nominal" -> nominal = parser.getValueAsDouble(Double.NaN);
                case "Value" -> value = parser.getValueAsDouble(Double.NaN);
                case "Previous" -> previous = parser.getValueAsDouble(Double.NaN);
                default -> { }
            }
            parser.skipChildren();
        }
        return rate(code, name, nominal, value, previous, date);
    }

    private static void require(JsonToken actual, JsonToken expected) throws IOException {
        if (actual != expected) {
            throw new IOException("Expected " + expected + ", got " + actual);
        }
    }

    private static CurrencyRate rate(String code, String name, double nominal, double value,
                                     double previous, LocalDate date) throws IOException {
        if (name == null || name.isBlank() || !Double.isFinite(nominal) || nominal <= 0
                || !Double.isFinite(value) || !Double.isFinite(previous)) {
            throw new IOException("Invalid currency " + code);
        }
        double unitRate = value / nominal;
        double unitChange = unitRate - previous / nominal;
        return new CurrencyRate(code, name, round(unitRate), round(unitChange), date);
    }

    private static double round(double value) {
        return Math.round(value * 10_000) / 10_000.0;
    }
}
