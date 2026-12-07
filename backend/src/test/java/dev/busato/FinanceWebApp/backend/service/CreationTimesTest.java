package dev.busato.FinanceWebApp.backend.service;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class CreationTimesTest {

  @Test
  void v7Id_ReturnsEmbeddedMillis() {
    Instant created = Instant.parse("2026-12-01T10:15:30.123Z");
    UUID id = new UUID(created.toEpochMilli() << 16 | 0x7000L, 0x8000000000000000L);

    assertEquals(created, CreationTimes.creationInstant(id, LocalDate.of(2020, 1, 1)));
  }

  @Test
  void legacyV4Id_FallsBackToTransactionDateStartOfDayRome() {
    UUID id = UUID.randomUUID();

    assertEquals(
        Instant.parse("2026-11-30T23:00:00Z"),
        CreationTimes.creationInstant(id, LocalDate.of(2026, 12, 1)));
  }
}
