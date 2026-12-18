package com.currencyparser.services;

import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

@Component
@ConditionalOnProperty(name = "app.scheduler.enabled", havingValue = "true", matchIfMissing = true)
public class ParserScheduler {
    private static final Logger LOG = LoggerFactory.getLogger(ParserScheduler.class);
    private static final ZoneId SOURCE_ZONE = ZoneId.of("Europe/Moscow");
    private final CurrencyRateService service;
    private final ScheduledExecutorService scheduler = Executors.newSingleThreadScheduledExecutor(
            action -> new Thread(action, "currency-scheduler"));
    private final AtomicInteger threadId = new AtomicInteger();
    private final ThreadPoolExecutor workers = new ThreadPoolExecutor(
            4, 4, 0, TimeUnit.SECONDS, new ArrayBlockingQueue<>(16),
            action -> new Thread(action, "currency-import-" + threadId.incrementAndGet()));

    public ParserScheduler(CurrencyRateService service) {
        this.service = service;
    }

    @EventListener(ApplicationReadyEvent.class)
    public void start() {
        scheduler.execute(() -> importDays(10));
        scheduler.scheduleWithFixedDelay(() -> importDays(1), 10, 10, TimeUnit.MINUTES);
    }

    private void importDays(int days) {
        LocalDate today = LocalDate.now(SOURCE_ZONE);
        var counts = new EnumMap<CurrencyRateService.ImportResult, Integer>(CurrencyRateService.ImportResult.class);
        List<CompletableFuture<CurrencyRateService.ImportResult>> pending = new ArrayList<>(days);
        for (int i = 0; i < days; i++) {
            LocalDate date = today.minusDays(i);
            try {
                pending.add(CompletableFuture.supplyAsync(() -> service.loadForDate(date), workers)
                        .exceptionally(error -> {
                            LOG.error("scheduled_import_date={} result=failed", date, error);
                            return CurrencyRateService.ImportResult.FAILED;
                        }));
            } catch (RejectedExecutionException error) {
                LOG.warn("scheduled_import_date={} result=rejected", date);
                counts.merge(CurrencyRateService.ImportResult.FAILED, 1, Integer::sum);
            }
        }
        for (var future : pending) {
            try {
                counts.merge(future.get(), 1, Integer::sum);
            } catch (InterruptedException stopped) {
                Thread.currentThread().interrupt();
                return;
            } catch (java.util.concurrent.ExecutionException unexpected) {
                LOG.error("scheduled_import result=failed", unexpected);
                counts.merge(CurrencyRateService.ImportResult.FAILED, 1, Integer::sum);
            }
        }
        LOG.info("scheduled_import_days={} results={}", days, counts);
    }

    @PreDestroy
    public void stop() {
        scheduler.shutdownNow();
        workers.shutdownNow();
    }
}
