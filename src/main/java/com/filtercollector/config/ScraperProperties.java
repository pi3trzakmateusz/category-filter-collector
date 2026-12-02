package com.filtercollector.config;

import java.time.Duration;
import java.time.ZoneId;
import java.util.List;
import java.util.Locale;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.util.unit.DataSize;
import org.springframework.validation.annotation.Validated;

@Validated
@ConfigurationProperties("scraper")
public record ScraperProperties(@Valid @NotNull Schedule schedule,
                                @Valid @NotNull Http http,
                                @NotEmpty List<@Valid @NotNull HostEntry> hosts) {

    public record Schedule(@NotBlank String cron, @NotNull ZoneId zone) {
    }

    public record Http(@NotBlank String userAgent,
                       @NotNull Duration timeout,
                       @NotNull DataSize maxBodySize,
                       @Min(1) int maxAttempts,
                       @NotNull Duration initialBackoff,
                       @NotNull Duration maxRetryAfter,
                       @Min(0) int maxRedirects,
                       @NotNull Duration minDelayPerHost) {
    }

    public record HostEntry(@NotBlank String host,
                            @NotBlank String retailer,
                            boolean allowInsecure,
                            @NotEmpty List<@NotBlank String> categories) {

        public HostEntry {
            host = host == null ? null : host.strip().toLowerCase(Locale.ROOT);
        }
    }
}
