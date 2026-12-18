package com.currencyparser.services;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import io.micrometer.tracing.Span;
import io.micrometer.tracing.Tracer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

import java.time.LocalDate;
import java.util.EnumMap;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;

@Component
public class CurrencyTelemetry {
    public enum Stage { FETCH, PARSE, PERSIST }

    private static final Logger LOG = LoggerFactory.getLogger(CurrencyTelemetry.class);
    private final Tracer tracer;
    private final Timer parseDuration;
    private final Counter parseSuccess;
    private final Counter parseFailure;
    private final Counter rowsWritten;
    private final Counter unavailable;
    private final Counter importFailure;
    private final Map<Stage, Timer> stages = new EnumMap<>(Stage.class);

    public CurrencyTelemetry(MeterRegistry meters, ObjectProvider<Tracer> tracer) {
        this.tracer = tracer.getIfAvailable();
        parseDuration = meters.timer("currency.parse.duration");
        parseSuccess = meters.counter("currency.parse.attempts", "result", "success");
        parseFailure = meters.counter("currency.parse.attempts", "result", "failure");
        rowsWritten = meters.counter("currency.records.written");
        unavailable = meters.counter("currency.import.misses", "reason", "archive_not_found");
        importFailure = meters.counter("currency.import.misses", "reason", "failed");
        for (Stage stage : Stage.values()) {
            stages.put(stage, meters.timer("currency.import.stage.duration", "stage", stage.name().toLowerCase(java.util.Locale.ROOT)));
        }
    }

    public void rowsWritten(int count) {
        rowsWritten.increment(count);
    }

    public void notifyUnavailable() {
        unavailable.increment();
    }

    public void notifyImportFailure() {
        importFailure.increment();
    }

    public int runImport(LocalDate date, Supplier<Integer> action) {
        return trace("currency.import", date, action);
    }

    public <T> T stage(Stage stage, LocalDate date, Supplier<T> action) {
        long start = System.nanoTime();
        boolean ok = false;
        try {
            T result = trace("currency." + stage.name().toLowerCase(java.util.Locale.ROOT), date, action);
            ok = true;
            return result;
        } finally {
            long nanos = System.nanoTime() - start;
            stages.get(stage).record(nanos, TimeUnit.NANOSECONDS);
            if (stage == Stage.PARSE) {
                parseDuration.record(nanos, TimeUnit.NANOSECONDS);
                (ok ? parseSuccess : parseFailure).increment();
            }
            LOG.info("stage={} date={} duration_us={} result={}", stage, date, nanos / 1_000,
                    ok ? "success" : "failure");
        }
    }

    private <T> T trace(String name, LocalDate date, Supplier<T> action) {
        if (tracer == null) {
            return action.get();
        }
        Span span = tracer.nextSpan().name(name).tag("currency.date", date.toString()).start();
        try (Tracer.SpanInScope ignored = tracer.withSpan(span)) {
            return action.get();
        } catch (RuntimeException error) {
            span.error(error);
            throw error;
        } finally {
            span.end();
        }
    }
}
