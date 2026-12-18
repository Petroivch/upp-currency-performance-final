package com.currencyparser.configs;

import com.currencyparser.services.CbrRateParser;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.web.client.RestClient;

import java.net.http.HttpClient;
import java.time.Duration;

@Configuration(proxyBeanMethods = false)
public class ParserConfiguration {
    @Bean
    CbrRateParser cbrRateParser(ObjectMapper mapper) {
        return new CbrRateParser(mapper);
    }

    @Bean
    RestClient currencyRestClient(RestClient.Builder builder) {
        HttpClient client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(3)).build();
        var factory = new JdkClientHttpRequestFactory(client);
        factory.setReadTimeout(Duration.ofSeconds(5));
        return builder.requestFactory(factory).build();
    }
}
