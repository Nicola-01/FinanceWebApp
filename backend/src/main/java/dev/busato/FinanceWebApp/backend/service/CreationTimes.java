package dev.busato.FinanceWebApp.backend.service;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.UUID;

/** Transactions have no createdAt column: the creation time is read from the UUIDv7 id. */
public final class CreationTimes {

  private static final ZoneId ROME = ZoneId.of("Europe/Rome");

  private CreationTimes() {}

  /**
   * Top 48 bits of a UUIDv7 are the Unix epoch millis. Legacy (non-v7) ids fall back to the
   * transaction date at start of day, Europe/Rome.
   */
  public static Instant creationInstant(UUID id, LocalDate transactionDate) {
    if (id.version() == 7) {
      return Instant.ofEpochMilli(id.getMostSignificantBits() >>> 16);
    }
    return transactionDate.atStartOfDay(ROME).toInstant();
  }
}
