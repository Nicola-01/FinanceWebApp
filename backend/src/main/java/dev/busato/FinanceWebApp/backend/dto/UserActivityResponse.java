package dev.busato.FinanceWebApp.backend.dto;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

/** Counts-only usage stats for one user (never amounts). */
public record UserActivityResponse(
    int walletsOwned,
    long totalTransactions,
    long manualCount,
    long importedCount,
    long recurringCount,
    long bulkImportedCount,
    Instant firstAddedAt,
    Instant lastAddedAt,
    int activeDaysLast30,
    double avgPerWeek,
    List<WeekCount> weekly) {

  /** Transactions created in the week starting on {@code weekStart} (a Monday). */
  public record WeekCount(LocalDate weekStart, int count) {}
}
