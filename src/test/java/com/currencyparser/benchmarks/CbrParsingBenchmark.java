package com.currencyparser.benchmarks;

import com.currencyparser.entities.CurrencyRate;
import com.currencyparser.fixtures.FixtureData;
import com.currencyparser.services.CbrRateParser;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.openjdk.jmh.annotations.Benchmark;
import org.openjdk.jmh.annotations.BenchmarkMode;
import org.openjdk.jmh.annotations.Fork;
import org.openjdk.jmh.annotations.Measurement;
import org.openjdk.jmh.annotations.Mode;
import org.openjdk.jmh.annotations.OutputTimeUnit;
import org.openjdk.jmh.annotations.Param;
import org.openjdk.jmh.annotations.Scope;
import org.openjdk.jmh.annotations.Setup;
import org.openjdk.jmh.annotations.State;
import org.openjdk.jmh.annotations.Warmup;

import java.io.IOException;
import java.time.LocalDate;
import java.util.List;
import java.util.concurrent.TimeUnit;

@State(Scope.Thread)
@Fork(value = 2, jvmArgsAppend = {"-Xms256m", "-Xmx256m", "-XX:+UseG1GC"})
@Warmup(iterations = 3, time = 1)
@Measurement(iterations = 5, time = 1)
@BenchmarkMode(Mode.AverageTime)
@OutputTimeUnit(TimeUnit.MICROSECONDS)
public class CbrParsingBenchmark {
    @Param({"48", "480"})
    public int otherCurrencies;

    private CbrRateParser parser;
    private LocalDate date;
    private byte[] archive;

    @Setup
    public void prepare() throws IOException {
        ObjectMapper mapper = new ObjectMapper();
        parser = new CbrRateParser(mapper);
        date = LocalDate.of(2026, 10, 21);
        archive = mapper.writeValueAsBytes(FixtureData.archive(date, otherCurrencies));
        if (!parser.parseTree(archive, date).equals(parser.parseStream(archive, date))) {
            throw new IllegalStateException("Parser outputs differ");
        }
    }

    @Benchmark
    public List<CurrencyRate> legacyTree() throws IOException {
        return parser.parseTree(archive, date);
    }

    @Benchmark
    public List<CurrencyRate> streaming() throws IOException {
        return parser.parseStream(archive, date);
    }
}
