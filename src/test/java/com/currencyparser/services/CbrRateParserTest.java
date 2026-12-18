package com.currencyparser.services;

import com.currencyparser.entities.Currencies;
import com.currencyparser.entities.CurrencyRate;
import com.currencyparser.fixtures.FixtureData;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class CbrRateParserTest {
    private final ObjectMapper mapper = new ObjectMapper();
    private final CbrRateParser parser = new CbrRateParser(mapper);
    private final LocalDate date = LocalDate.of(2026, 10, 21);

    @Test
    void bothParsersProduceSameSelectedCurrencies() throws IOException {
        byte[] source = mapper.writeValueAsBytes(FixtureData.archive(date, 48));
        List<CurrencyRate> baseline = parser.parseTree(source, date);
        List<CurrencyRate> optimized = parser.parseStream(source, date);
        assertEquals(Currencies.CODES, optimized.stream().map(CurrencyRate::code).toList());
        assertEquals(baseline, optimized);
        assertEquals(FixtureData.rates(date), optimized);
    }

    @Test
    void normalizesNominalAndChange() throws IOException {
        byte[] source = """
                {"Valute":{"USD":{"Name":"Dollar","Value":95.5,"Previous":95.0,"Nominal":1},
                "JPY":{"Name":"Yen","Value":62.0,"Previous":63.0,"Nominal":100},
                "AUD":{"Name":"Other","Value":60.0,"Previous":61.0,"Nominal":1}}}
                """.getBytes(StandardCharsets.UTF_8);
        var rates = parser.parseStream(source, date);
        assertEquals(List.of("USD", "JPY"), rates.stream().map(CurrencyRate::code).toList());
        assertEquals(95.5, rates.get(0).rate());
        assertEquals(0.5, rates.get(0).change());
        assertEquals(0.62, rates.get(1).rate());
        assertEquals(-0.01, rates.get(1).change());
    }

    @Test
    void rejectsMalformedInputInBothModes() {
        for (String invalid : List.of("{\"Valute\":", "{}", "{\"Valute\":{}}1",
                "{\"Valute\":{\"JPY\":{\"Name\":\"Yen\",\"Value\":60,\"Previous\":61,\"Nominal\":0}}}")) {
            byte[] source = invalid.getBytes(StandardCharsets.UTF_8);
            assertThrows(IOException.class, () -> parser.parseTree(source, date));
            assertThrows(IOException.class, () -> parser.parseStream(source, date));
        }
    }
}
