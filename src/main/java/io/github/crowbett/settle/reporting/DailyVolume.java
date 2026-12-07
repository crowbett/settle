package io.github.crowbett.settle.reporting;

import java.time.LocalDate;
import java.util.List;

/** Transfers completed on one UTC day, per currency. Amounts are in minor units and never mix currencies. */
record DailyVolume(LocalDate day, List<CurrencyVolume> currencies) {

    record CurrencyVolume(String currency, long transferCount, long amount) {}
}
