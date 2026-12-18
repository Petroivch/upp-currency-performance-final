package com.currencyparser.controllers;

import com.currencyparser.fixtures.FixtureData;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDate;

@RestController
@ConditionalOnProperty(name = "app.fixture.enabled", havingValue = "true")
public class CurrencyFixtureController {
    @GetMapping("/archive/{year}/{month}/{day}/daily_json.js")
    public ResponseEntity<?> archive(@PathVariable int year, @PathVariable int month, @PathVariable int day) {
        LocalDate date = LocalDate.of(year, month, day);
        if (date.equals(LocalDate.of(1999, 12, 31))) {
            return ResponseEntity.notFound().build();
        }
        if (date.equals(LocalDate.of(1999, 12, 30))) {
            return ResponseEntity.ok().contentType(MediaType.APPLICATION_JSON).body("{\"Valute\":");
        }
        return ResponseEntity.ok(FixtureData.archive(date, 48));
    }
}
