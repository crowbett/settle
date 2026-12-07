package io.github.crowbett.settle.reporting;

import io.github.crowbett.settle.reporting.DailyVolume.CurrencyVolume;
import java.time.LocalDate;
import java.util.List;
import java.util.Objects;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Operator report across every client, so the security module grants it to the admin scope only. Eventually
 * consistent: a transfer appears once its event has been consumed, typically well under a second after commit.
 */
@RestController
class DailyVolumeController {

    private final JdbcClient jdbc;

    DailyVolumeController(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @GetMapping("/api/v1/reports/daily-volume")
    DailyVolume dailyVolume(@RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate day) {
        List<CurrencyVolume> currencies = jdbc.sql("""
                        select currency, transfer_count, amount from daily_volume
                        where day = :day order by currency
                        """).param("day", day).query(CurrencyVolume.class).stream()
                .map(Objects::requireNonNull) // the row mapper never yields null; JdbcClient's signature allows it
                .toList();
        return new DailyVolume(day, currencies);
    }
}
