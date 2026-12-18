package com.currencyparser.configs;

import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;

@Component
public class ParserMode {
    private final boolean baseline;

    public ParserMode(Environment environment) {
        if (environment.matchesProfiles("baseline") && environment.matchesProfiles("optimized")) {
            throw new IllegalArgumentException("Select only one parser profile");
        }
        baseline = environment.matchesProfiles("baseline");
    }

    public boolean baseline() {
        return baseline;
    }

    public String name() {
        return baseline ? "baseline" : "optimized";
    }
}
