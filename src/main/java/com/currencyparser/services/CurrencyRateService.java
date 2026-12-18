package com.currencyparser.services;

import com.currencyparser.configs.ParserMode;
import com.currencyparser.entities.CurrencyRate;
import com.currencyparser.entities.RateSort;
import com.currencyparser.repositories.CurrencyRateRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.web.client.HttpClientErrorException;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.time.LocalDate;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.locks.ReentrantLock;

import static com.currencyparser.services.CurrencyTelemetry.Stage.FETCH;
import static com.currencyparser.services.CurrencyTelemetry.Stage.PARSE;
import static com.currencyparser.services.CurrencyTelemetry.Stage.PERSIST;

@Service
public class CurrencyRateService {
    public enum ImportResult { LOADED, ALREADY_PRESENT, NOT_FOUND, FAILED }

    private static final Logger LOG = LoggerFactory.getLogger(CurrencyRateService.class);
    private final CurrencyRateRepository repository;
    private final CurrencyRateWriter writer;
    private final CurrencySource source;
    private final CbrRateParser parser;
    private final CurrencyTelemetry telemetry;
    private final ParserMode mode;
    private final ReentrantLock baselineWriteLock = new ReentrantLock();
    private final ConcurrentHashMap<LocalDate, CompletableFuture<ImportResult>> active = new ConcurrentHashMap<>();

    public CurrencyRateService(CurrencyRateRepository repository, CurrencyRateWriter writer,
                               CurrencySource source, CbrRateParser parser, CurrencyTelemetry telemetry,
                               ParserMode mode) {
        this.repository = repository;
        this.writer = writer;
        this.source = source;
        this.parser = parser;
        this.telemetry = telemetry;
        this.mode = mode;
    }

    public List<CurrencyRate> find(String code, LocalDate date, String sortBy, boolean desc) {
        String normalizedCode = code == null ? null : code.toUpperCase(Locale.ROOT);
        RateSort sort = RateSort.from(sortBy);
        if (mode.baseline()) {
            if (date != null) {
                loadForDate(date);
            }
            return repository.findAll().parallelStream()
                    .filter(rate -> normalizedCode == null || rate.code().equals(normalizedCode))
                    .filter(rate -> date == null || rate.date().equals(date))
                    .sorted(sort.comparator(desc))
                    .toList();
        }

        List<CurrencyRate> current = repository.find(normalizedCode, date, sort, desc);
        if (date == null || !current.isEmpty()) {
            return current;
        }
        ImportResult result = loadForDate(date);
        return (result == ImportResult.LOADED || result == ImportResult.ALREADY_PRESENT)
                ? repository.find(normalizedCode, date, sort, desc) : current;
    }

    public ImportResult loadForDate(LocalDate date) {
        if (mode.baseline()) {
            return repository.existsByDate(date) ? ImportResult.ALREADY_PRESENT : loadMissing(date);
        }
        CompletableFuture<ImportResult> ours = new CompletableFuture<>();
        CompletableFuture<ImportResult> existing = active.putIfAbsent(date, ours);
        if (existing != null) {
            return existing.join();
        }
        try {
            ImportResult result = repository.existsByDate(date) ? ImportResult.ALREADY_PRESENT : loadMissing(date);
            ours.complete(result);
            return result;
        } catch (RuntimeException | Error problem) {
            ours.completeExceptionally(problem);
            throw problem;
        } finally {
            active.remove(date, ours);
        }
    }

    private ImportResult loadMissing(LocalDate date) {
        try {
            int rows = telemetry.runImport(date, () -> {
                byte[] archive = telemetry.stage(FETCH, date, () -> source.fetch(date));
                List<CurrencyRate> rates = telemetry.stage(PARSE, date, () -> parse(archive, date));
                int inserted = telemetry.stage(PERSIST, date, () -> write(date, rates));
                telemetry.rowsWritten(inserted);
                return inserted;
            });
            LOG.info("import_date={} rows_written={}", date, rows);
            return rows == 0 ? ImportResult.ALREADY_PRESENT : ImportResult.LOADED;
        } catch (HttpClientErrorException.NotFound error) {
            telemetry.notifyUnavailable();
            LOG.info("import_date={} result=archive_not_found", date);
            return ImportResult.NOT_FOUND;
        } catch (RuntimeException error) {
            telemetry.notifyImportFailure();
            LOG.warn("import_date={} result=failed error={}", date, error.getClass().getSimpleName(), error);
            return ImportResult.FAILED;
        }
    }

    private List<CurrencyRate> parse(byte[] archive, LocalDate date) {
        try {
            List<CurrencyRate> rates = mode.baseline() ? parser.parseTree(archive, date) : parser.parseStream(archive, date);
            if (rates.isEmpty()) {
                throw new IOException("No supported currencies in archive");
            }
            return rates;
        } catch (IOException error) {
            throw new UncheckedIOException(error);
        }
    }

    private int write(LocalDate date, List<CurrencyRate> rates) {
        if (!mode.baseline()) {
            return writer.insertBatch(rates);
        }
        baselineWriteLock.lock();
        try {
            if (repository.existsByDate(date)) {
                return 0;
            }
            int inserted = writer.insertOneAtATime(rates);
            for (CurrencyRate rate : rates) {
                LOG.debug("date={} code={} rate={} change={}", date, rate.code(), rate.rate(), rate.change());
            }
            return inserted;
        } finally {
            baselineWriteLock.unlock();
        }
    }
}
