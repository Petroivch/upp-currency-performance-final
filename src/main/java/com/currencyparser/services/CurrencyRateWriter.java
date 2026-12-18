package com.currencyparser.services;

import com.currencyparser.entities.CurrencyRate;
import com.currencyparser.repositories.CurrencyRateRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

@Service
public class CurrencyRateWriter {
    private final CurrencyRateRepository repository;

    public CurrencyRateWriter(CurrencyRateRepository repository) {
        this.repository = repository;
    }

    @Transactional
    public int insertOneAtATime(List<CurrencyRate> rates) {
        int written = 0;
        for (CurrencyRate rate : rates) {
            written += repository.insert(rate);
        }
        return written;
    }

    @Transactional
    public int insertBatch(List<CurrencyRate> rates) {
        return repository.insertNew(rates);
    }
}
