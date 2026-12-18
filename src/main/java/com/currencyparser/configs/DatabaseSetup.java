package com.currencyparser.configs;

import com.currencyparser.entities.CurrencyRate;
import com.currencyparser.fixtures.FixtureData;
import com.currencyparser.repositories.CurrencyRateRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

@Component
@Order(0)
public class DatabaseSetup implements ApplicationRunner {
    private static final Logger LOG = LoggerFactory.getLogger(DatabaseSetup.class);
    private final CurrencyRateRepository repository;
    private final ParserMode mode;
    private final int days;
    private final LocalDate lastDate;

    public DatabaseSetup(CurrencyRateRepository repository, ParserMode mode,
                         @Value("${app.seed.days:0}") int days, @Value("${app.seed.end:2026-10-21}") String lastDate) {
        this.repository = repository;
        this.mode = mode;
        if (days < 0 || days > 40_000) {
            throw new IllegalArgumentException("app.seed.days must be between 0 and 40000");
        }
        this.days = days;
        this.lastDate = LocalDate.parse(lastDate);
    }

    @Override
    public void run(ApplicationArguments arguments) {
        if (!mode.baseline()) {
            repository.createIndexes();
        }
        if (days > 0) {
            List<CurrencyRate> rates = new ArrayList<>(days * 5);
            for (int i = 0; i < days; i++) {
                rates.addAll(FixtureData.rates(lastDate.minusDays(i)));
            }
            repository.seed(rates);
            LOG.info("mode={} seed_rows={} seed_end={}", mode.name(), rates.size(), lastDate);
        }
    }
}
