package com.currencyparser.controllers;

import com.currencyparser.configs.ParserMode;
import com.currencyparser.repositories.CurrencyRateRepository;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDate;
import java.util.Locale;

@RestController
@ConditionalOnProperty(name = "app.diagnostics.enabled", havingValue = "true")
public class QueryPlanController {
    private final ParserMode mode;
    private final CurrencyRateRepository repository;

    public QueryPlanController(ParserMode mode, CurrencyRateRepository repository) {
        this.mode = mode;
        this.repository = repository;
    }

    @GetMapping(value = "/diagnostics/query-plan", produces = MediaType.TEXT_PLAIN_VALUE)
    public String explain(@RequestParam(defaultValue = "USD") String code,
                          @RequestParam(defaultValue = "2026-10-21")
                          @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date) {
        return "mode=" + mode.name() + "\n"
                + repository.explain(mode.baseline(), code.toUpperCase(Locale.ROOT), date);
    }
}
