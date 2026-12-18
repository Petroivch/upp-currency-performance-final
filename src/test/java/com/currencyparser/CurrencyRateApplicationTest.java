package com.currencyparser;

import com.currencyparser.entities.CurrencyRate;
import com.currencyparser.fixtures.FixtureData;
import com.currencyparser.services.CurrencyRateWriter;
import com.currencyparser.services.CurrencySource;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.micrometer.core.instrument.MeterRegistry;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.http.HttpStatus;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "app.scheduler.enabled=false",
        "app.seed.days=4",
        "app.diagnostics.enabled=true",
        "spring.datasource.url=jdbc:h2:mem:integrationrates;DB_CLOSE_DELAY=-1",
        "management.tracing.enabled=false"
})
class CurrencyRateApplicationTest {
    @Autowired
    private TestRestTemplate http;
    @Autowired
    private MeterRegistry meters;
    @Autowired
    private ObjectMapper mapper;
    @Autowired
    private CurrencyRateWriter writer;
    @MockBean
    private CurrencySource source;

    @Test
    void filtersDatesAndCodesAndSorts() {
        var filtered = http.getForEntity("/answer?code=usd&sortBy=date&desc=true", CurrencyRate[].class);
        assertEquals(HttpStatus.OK, filtered.getStatusCode());
        var items = java.util.Arrays.asList(filtered.getBody());
        assertTrue(items.stream().allMatch(item -> item.code().equals("USD")));
        var dates = items.stream().map(CurrencyRate::date).toList();
        assertEquals(dates.stream().sorted(java.util.Comparator.reverseOrder()).toList(), dates);
        assertEquals(java.util.List.of(LocalDate.of(2026, 10, 21), LocalDate.of(2026, 10, 20),
                LocalDate.of(2026, 10, 19), LocalDate.of(2026, 10, 18)),
                dates.stream().filter(date -> !date.isBefore(LocalDate.of(2026, 10, 18))
                        && !date.isAfter(LocalDate.of(2026, 10, 21))).toList());
        var one = http.getForEntity("/answer/2026-10-21/Jpy", CurrencyRate.class);
        assertEquals(HttpStatus.OK, one.getStatusCode());
        assertEquals("JPY", one.getBody().code());
        assertEquals(HttpStatus.NOT_FOUND, http.getForEntity("/answer/2026-10-21/AUD",
                CurrencyRate.class).getStatusCode());
        assertTrue(http.getForObject("/actuator/health", String.class).contains("UP"));
        assertTrue(http.getForObject("/actuator/info", String.class).contains("Currency Rate Parser"));
    }

    @Test
    void importsConcurrentRequestsForOneDateOnlyOnce() throws Exception {
        LocalDate date = LocalDate.of(2026, 10, 23);
        byte[] sourceJson = mapper.writeValueAsBytes(FixtureData.archive(date, 48));
        when(source.fetch(date)).thenAnswer(request -> {
            Thread.sleep(100);
            return sourceJson;
        });
        double initial = meters.get("currency.records.written").counter().count();
        var pool = Executors.newFixedThreadPool(8);
        try {
            var pending = new ArrayList<java.util.concurrent.Future<HttpStatus>>();
            for (int i = 0; i < 12; i++) {
                pending.add(pool.submit(() -> HttpStatus.valueOf(http.getForEntity(
                        "/answer/2026-10-23/USD", CurrencyRate.class).getStatusCode().value())));
            }
            for (var response : pending) {
                assertEquals(HttpStatus.OK, response.get(8, TimeUnit.SECONDS));
            }
        } finally {
            pool.shutdownNow();
        }
        verify(source, times(1)).fetch(date);
        assertEquals(initial + 5, meters.get("currency.records.written").counter().count());
        assertEquals(5, http.getForObject("/answer?date=2026-10-23", CurrencyRate[].class).length);
    }

    @Test
    void failedParseDoesNotIncrementRecordsWritten() {
        LocalDate date = LocalDate.of(2026, 10, 24);
        when(source.fetch(date)).thenReturn(new byte[]{'{', '"'});
        double initialRows = meters.get("currency.records.written").counter().count();
        double initialErrors = meters.get("currency.parse.attempts").tag("result", "failure").counter().count();
        assertEquals(HttpStatus.NOT_FOUND, http.getForEntity("/answer/2026-10-24/USD", CurrencyRate.class)
                .getStatusCode());
        assertEquals(initialRows, meters.get("currency.records.written").counter().count());
        assertEquals(initialErrors + 1,
                meters.get("currency.parse.attempts").tag("result", "failure").counter().count());
    }

    @Test
    void batchWritesOnlyMissingDateAndCodePairs() {
        var fixture = FixtureData.rates(LocalDate.of(2026, 9, 1));
        assertEquals(5, writer.insertBatch(fixture));
        assertEquals(0, writer.insertBatch(fixture));
    }
}
