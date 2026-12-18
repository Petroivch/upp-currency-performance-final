package com.currencyparser.services;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestClient;

import java.net.URI;
import java.time.LocalDate;
import java.util.Locale;

@Service
public class CurrencySource {
    private final RestClient client;
    private final String url;

    public CurrencySource(RestClient currencyRestClient, @Value("${app.source.url}") String url) {
        this.client = currencyRestClient;
        this.url = url;
    }

    public byte[] fetch(LocalDate date) {
        URI uri = URI.create(String.format(Locale.ROOT, url, date.getYear(),
                date.getMonthValue(), date.getDayOfMonth()));
        byte[] response = client.get().uri(uri).retrieve().body(byte[].class);
        if (response == null || response.length == 0) {
            throw new IllegalStateException("Empty currency archive response");
        }
        return response;
    }
}
