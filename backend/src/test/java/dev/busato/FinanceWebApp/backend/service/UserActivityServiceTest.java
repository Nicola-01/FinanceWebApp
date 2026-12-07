package dev.busato.FinanceWebApp.backend.service;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

import dev.busato.FinanceWebApp.backend.dto.UserActivityResponse;
import dev.busato.FinanceWebApp.backend.exceptions.UserNotFoundException;
import dev.busato.FinanceWebApp.backend.model.WalletAccess;
import dev.busato.FinanceWebApp.backend.repository.TransactionRepository;
import dev.busato.FinanceWebApp.backend.repository.TransactionRepository.ActivityRow;
import dev.busato.FinanceWebApp.backend.repository.UserRepository;
import dev.busato.FinanceWebApp.backend.repository.WalletAccessRepository;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class UserActivityServiceTest {

  // Monday 2026-12-07 13:00 Europe/Rome
  private static final Instant NOW = Instant.parse("2026-12-07T12:00:00Z");

  @Mock private UserRepository userRepository;
  @Mock private WalletAccessRepository walletAccessRepository;
  @Mock private TransactionRepository transactionRepository;

  private UserActivityService service;
  private UUID userId;

  @BeforeEach
  void setUp() {
    service =
        new UserActivityService(
            userRepository,
            walletAccessRepository,
            transactionRepository,
            Clock.fixed(NOW, ZoneOffset.UTC));
    userId = UUID.randomUUID();
    lenient().when(userRepository.existsById(userId)).thenReturn(true);
  }

  @Test
  void unknownUser_ThrowsNotFound() {
    UUID unknown = UUID.randomUUID();
    when(userRepository.existsById(unknown)).thenReturn(false);

    assertThrows(UserNotFoundException.class, () -> service.getActivity(unknown));
  }

  @Test
  void emptyUser_ReturnsZeros_NullDates_AndTwelveZeroWeeks() {
    when(transactionRepository.findActivityRowsInWalletsOwnedBy(
            userId, WalletAccess.WalletRole.OWNER, WalletAccess.InvitationStatus.ACCEPTED))
        .thenReturn(List.of());

    UserActivityResponse r = service.getActivity(userId);

    assertEquals(0, r.walletsOwned());
    assertEquals(0, r.totalTransactions());
    assertEquals(0, r.manualCount());
    assertEquals(0, r.importedCount());
    assertEquals(0, r.recurringCount());
    assertEquals(0, r.bulkImportedCount());
    assertNull(r.firstAddedAt());
    assertNull(r.lastAddedAt());
    assertEquals(0, r.activeDaysLast30());
    assertEquals(0.0, r.avgPerWeek());
    assertEquals(12, r.weekly().size());
    assertTrue(r.weekly().stream().allMatch(w -> w.count() == 0));
  }

  @Test
  void countsSplitByKind_AndFirstLastCreation() {
    when(walletAccessRepository.countByUserIdAndRoleAndStatus(
            userId, WalletAccess.WalletRole.OWNER, WalletAccess.InvitationStatus.ACCEPTED))
        .thenReturn(2L);
    Instant oldest = Instant.parse("2026-10-15T08:00:00Z"); // recurring, so not in timing
    List<ActivityRow> rows =
        List.of(
            row(v7At(NOW), false, null), // manual, created now
            row(UUID.randomUUID(), false, null, LocalDate.of(2026, 12, 1)), // legacy manual
            row(v7At(Instant.parse("2026-11-20T10:00:00Z")), true, null), // imported
            row(v7At(oldest), false, UUID.randomUUID())); // recurring
    when(transactionRepository.findActivityRowsInWalletsOwnedBy(eq(userId), any(), any()))
        .thenReturn(rows);

    UserActivityResponse r = service.getActivity(userId);

    assertEquals(2, r.walletsOwned());
    assertEquals(4, r.totalTransactions());
    assertEquals(2, r.manualCount());
    assertEquals(1, r.importedCount());
    assertEquals(1, r.recurringCount());
    // oldest manual row is the legacy one (date fallback); the recurring one is excluded
    assertEquals(Instant.parse("2026-11-30T23:00:00Z"), r.firstAddedAt());
    assertEquals(NOW, r.lastAddedAt());
  }

  @Test
  void weeklyBuckets_ZeroFilledGaps_ActiveDays_AndAverage() {
    List<ActivityRow> rows =
        List.of(
            row(v7At(NOW), false, null), // this week, today
            row(v7At(Instant.parse("2026-12-03T08:00:00Z")), false, null), // last week
            row(v7At(Instant.parse("2026-12-03T09:00:00Z")), false, null), // same day
            row(v7At(Instant.parse("2026-09-21T10:00:00Z")), false, null), // first window week
            row(v7At(Instant.parse("2026-09-20T10:00:00Z")), false, null)); // outside window
    when(transactionRepository.findActivityRowsInWalletsOwnedBy(eq(userId), any(), any()))
        .thenReturn(rows);

    UserActivityResponse r = service.getActivity(userId);

    assertEquals(5, r.totalTransactions());
    assertEquals(2, r.activeDaysLast30());
    // 4 transactions inside the 12-week window (the 09-20 one is out) / 12 = 0.33 -> 0.3
    assertEquals(0.3, r.avgPerWeek());

    assertEquals(12, r.weekly().size());
    assertEquals(LocalDate.of(2026, 9, 21), r.weekly().get(0).weekStart());
    assertEquals(LocalDate.of(2026, 12, 7), r.weekly().get(11).weekStart());
    assertEquals(1, r.weekly().get(0).count());
    assertEquals(2, r.weekly().get(10).count());
    assertEquals(1, r.weekly().get(11).count());
    assertEquals(4, r.weekly().stream().mapToInt(UserActivityResponse.WeekCount::count).sum());
  }

  @Test
  void automatedRows_DoNotMoveTimingMetrics() {
    Instant manualAt = Instant.parse("2026-12-03T08:00:00Z");
    List<ActivityRow> rows =
        List.of(
            row(v7At(manualAt), false, null), // manual, the only timing source
            row(v7At(NOW), true, null), // imported today, must be ignored for timing
            row(v7At(NOW), false, UUID.randomUUID())); // recurring today, must be ignored
    when(transactionRepository.findActivityRowsInWalletsOwnedBy(eq(userId), any(), any()))
        .thenReturn(rows);

    UserActivityResponse r = service.getActivity(userId);

    assertEquals(3, r.totalTransactions());
    assertEquals(1, r.manualCount());
    assertEquals(1, r.importedCount());
    assertEquals(1, r.recurringCount());
    assertEquals(manualAt, r.firstAddedAt());
    assertEquals(manualAt, r.lastAddedAt());
    assertEquals(1, r.activeDaysLast30());
    assertEquals(1, r.weekly().get(11).count() + r.weekly().get(10).count());
    assertEquals(0, r.weekly().get(11).count());
    assertEquals(0.1, r.avgPerWeek());
  }

  @Test
  void burstOfTwelveRowsOneSecondApart_IsBulkImport_AndOutOfTiming() {
    Instant burstStart = Instant.parse("2026-12-02T10:00:00Z");
    Instant oct = Instant.parse("2026-10-01T09:00:00Z");
    Instant nov = Instant.parse("2026-11-15T09:00:00Z");
    List<ActivityRow> rows = new ArrayList<>();
    for (int i = 0; i < 12; i++) {
      rows.add(row(v7At(burstStart.plusSeconds(i)), false, null));
    }
    rows.add(row(v7At(oct), false, null));
    rows.add(row(v7At(nov), false, null));
    rows.add(row(v7At(NOW), false, null));
    when(transactionRepository.findActivityRowsInWalletsOwnedBy(eq(userId), any(), any()))
        .thenReturn(rows);

    UserActivityResponse r = service.getActivity(userId);

    assertEquals(15, r.totalTransactions());
    assertEquals(12, r.bulkImportedCount());
    assertEquals(3, r.manualCount());
    assertEquals(oct, r.firstAddedAt());
    assertEquals(NOW, r.lastAddedAt());
    // Nov 15 and today fall in the last 30 days; the burst (Dec 2) contributes no active day
    assertEquals(2, r.activeDaysLast30());
    assertEquals(1, r.weekly().get(11).count());
    // oct, nov and today are inside the 12-week window: 3 / 12 = 0.25 -> 0.3
    assertEquals(3, r.weekly().stream().mapToInt(UserActivityResponse.WeekCount::count).sum());
    assertEquals(0.3, r.avgPerWeek());
  }

  @Test
  void nineRowsOneSecondApart_AreNotBulkImport() {
    Instant start = Instant.parse("2026-12-02T10:00:00Z");
    List<ActivityRow> rows = new ArrayList<>();
    for (int i = 0; i < 9; i++) {
      rows.add(row(v7At(start.plusSeconds(i)), false, null));
    }
    when(transactionRepository.findActivityRowsInWalletsOwnedBy(eq(userId), any(), any()))
        .thenReturn(rows);

    UserActivityResponse r = service.getActivity(userId);

    assertEquals(0, r.bulkImportedCount());
    assertEquals(9, r.manualCount());
  }

  @Test
  void tenRowsSixSecondsApart_AreNotBulkImport() {
    Instant start = Instant.parse("2026-12-02T10:00:00Z");
    List<ActivityRow> rows = new ArrayList<>();
    for (int i = 0; i < 10; i++) {
      rows.add(row(v7At(start.plusSeconds(6L * i)), false, null));
    }
    when(transactionRepository.findActivityRowsInWalletsOwnedBy(eq(userId), any(), any()))
        .thenReturn(rows);

    UserActivityResponse r = service.getActivity(userId);

    assertEquals(0, r.bulkImportedCount());
    assertEquals(10, r.manualCount());
  }

  @Test
  void legacyIds_AreNeverBulkImport() {
    List<ActivityRow> rows = new ArrayList<>();
    for (int i = 0; i < 12; i++) {
      rows.add(row(UUID.randomUUID(), false, null, LocalDate.of(2026, 12, 2)));
    }
    when(transactionRepository.findActivityRowsInWalletsOwnedBy(eq(userId), any(), any()))
        .thenReturn(rows);

    UserActivityResponse r = service.getActivity(userId);

    assertEquals(0, r.bulkImportedCount());
    assertEquals(12, r.manualCount());
  }

  private static UUID v7At(Instant created) {
    return new UUID(created.toEpochMilli() << 16 | 0x7000L, 0x8000000000000000L);
  }

  private static ActivityRow row(UUID id, boolean imported, UUID subscriptionId) {
    return row(id, imported, subscriptionId, LocalDate.of(2026, 1, 1));
  }

  private static ActivityRow row(UUID id, boolean imported, UUID subscriptionId, LocalDate date) {
    ActivityRow row = mock(ActivityRow.class);
    lenient().when(row.getId()).thenReturn(id);
    lenient().when(row.isImported()).thenReturn(imported);
    lenient().when(row.getSubscriptionId()).thenReturn(subscriptionId);
    lenient().when(row.getTransactionDate()).thenReturn(date);
    return row;
  }
}
