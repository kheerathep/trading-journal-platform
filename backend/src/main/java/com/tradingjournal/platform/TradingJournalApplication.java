package com.tradingjournal.platform;

import jakarta.annotation.PostConstruct;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

import java.util.Locale;
import java.util.TimeZone;

@SpringBootApplication
public class TradingJournalApplication {

    static {
        enforceUtcAndGregorianLocale();
    }

    public static void main(String[] args) {
        enforceUtcAndGregorianLocale();
        SpringApplication.run(TradingJournalApplication.class, args);
    }

    @PostConstruct
    public void initUtcTimezone() {
        enforceUtcAndGregorianLocale();
    }

    public static void enforceUtcAndGregorianLocale() {
        TimeZone.setDefault(TimeZone.getTimeZone("UTC"));
        Locale.setDefault(Locale.ROOT);
    }
}