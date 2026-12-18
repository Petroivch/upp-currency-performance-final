package com.currencyparser.controllers;

import com.currencyparser.entities.CurrencyRate;
import com.currencyparser.services.CurrencyRateService;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDate;
import java.util.List;

@RestController
@RequestMapping("/answer")
public class CurrencyRateController {
    private final CurrencyRateService service;

    public CurrencyRateController(CurrencyRateService service) {
        this.service = service;
    }

    @GetMapping
    public List<CurrencyRate> getRates(@RequestParam(required = false) String code,
                                       @RequestParam(required = false)
                                       @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date,
                                       @RequestParam(defaultValue = "date") String sortBy,
                                       @RequestParam(defaultValue = "false") boolean desc) {
        return service.find(code, date, sortBy, desc);
    }

    @GetMapping("/{date}/{code}")
    public ResponseEntity<CurrencyRate> getRate(@PathVariable @DateTimeFormat(iso = DateTimeFormat.ISO.DATE)
                                                LocalDate date, @PathVariable String code) {
        return service.find(code, date, "date", false).stream()
                .findFirst()
                .map(ResponseEntity::ok)
                .orElseGet(() -> ResponseEntity.notFound().build());
    }
}
