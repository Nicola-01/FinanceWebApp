package dev.busato.FinanceWebApp.backend.service;

import static dev.busato.FinanceWebApp.backend.model.WalletAccess.InvitationStatus.ACCEPTED;
import static dev.busato.FinanceWebApp.backend.model.WalletAccess.WalletRole.OWNER;

import dev.busato.FinanceWebApp.backend.dto.UserActivityResponse;
import dev.busato.FinanceWebApp.backend.dto.UserActivityResponse.WeekCount;
import dev.busato.FinanceWebApp.backend.exceptions.UserNotFoundException;
import dev.busato.FinanceWebApp.backend.repository.TransactionRepository;
import dev.busato.FinanceWebApp.backend.repository.TransactionRepository.ActivityRow;
import dev.busato.FinanceWebApp.backend.repository.UserRepository;
import dev.busato.FinanceWebApp.backend.repository.WalletAccessRepository;
import java.time.Clock;
import java.time.DayOfWeek;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.temporal.TemporalAdjusters;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

@Service
@RequiredArgsConstructor
public class UserActivityService {

  private static final ZoneId ROME = ZoneId.of("Europe/Rome");
  private static final int WEEKS = 12;
  // shortcut: CSV imports have no marker, detected by rhythm (≥10 rows ≤5s apart); add an import
  // flag on Transaction if this misfires.
  private static final Duration BULK_GAP = Duration.ofSeconds(5);
  private static final int BULK_MIN_RUN = 10;

  private final UserRepository userRepository;
  private final WalletAccessRepository walletAccessRepository;
  private final TransactionRepository transactionRepository;
  private final Clock clock;

  public UserActivityResponse getActivity(UUID userId) {
    if (!userRepository.existsById(userId)) {
      throw new UserNotFoundException(userId);
    }
    // Transaction has no createdBy, so a user's activity is the transactions in wallets they OWN.
    int walletsOwned =
        (int) walletAccessRepository.countByUserIdAndRoleAndStatus(userId, OWNER, ACCEPTED);
    List<ActivityRow> rows =
        transactionRepository.findActivityRowsInWalletsOwnedBy(userId, OWNER, ACCEPTED);

    LocalDate today = LocalDate.now(clock.withZone(ROME));
    LocalDate currentWeek = monday(today);
    LocalDate firstWeek = currentWeek.minusWeeks(WEEKS - 1);
    LocalDate last30Start = today.minusDays(29);

    long manual = 0;
    long bulk = 0;
    long imported = 0;
    long recurring = 0;
    Instant first = null;
    Instant last = null;
    Set<LocalDate> activeDays = new HashSet<>();
    Map<LocalDate, Integer> perWeek = new HashMap<>();
    List<ActivityRow> manualRows = new ArrayList<>();
    for (ActivityRow row : rows) {
      if (row.isImported()) {
        imported++;
      } else if (row.getSubscriptionId() != null) {
        recurring++;
      } else {
        manualRows.add(row);
      }
    }
    Set<UUID> bulkIds = detectBulkImports(manualRows);
    for (ActivityRow row : manualRows) {
      if (bulkIds.contains(row.getId())) {
        bulk++;
        continue;
      }
      manual++;
      // Timing metrics use plain manual rows only: imports, bulk imports and subscription runs are
      // excluded.
      Instant created = CreationTimes.creationInstant(row.getId(), row.getTransactionDate());
      if (first == null || created.isBefore(first)) first = created;
      if (last == null || created.isAfter(last)) last = created;

      LocalDate day = created.atZone(ROME).toLocalDate();
      if (!day.isBefore(last30Start)) activeDays.add(day);
      perWeek.merge(monday(day), 1, Integer::sum);
    }

    List<WeekCount> weekly = new ArrayList<>(WEEKS);
    long inWindow = 0;
    for (LocalDate week = firstWeek; !week.isAfter(currentWeek); week = week.plusWeeks(1)) {
      int count = perWeek.getOrDefault(week, 0);
      weekly.add(new WeekCount(week, count));
      inWindow += count;
    }
    double avgPerWeek = Math.round(inWindow / (double) WEEKS * 10) / 10.0;

    return new UserActivityResponse(
        walletsOwned,
        rows.size(),
        manual,
        imported,
        recurring,
        bulk,
        first,
        last,
        activeDays.size(),
        avgPerWeek,
        weekly);
  }

  /**
   * Finds bulk imports among manual rows: runs of at least {@link #BULK_MIN_RUN} rows where each is
   * created at most {@link #BULK_GAP} after the previous one. Legacy (non-v7) ids have no real
   * creation time, so they never take part.
   */
  private static Set<UUID> detectBulkImports(List<ActivityRow> manualRows) {
    List<Timed> timed =
        manualRows.stream()
            .filter(r -> r.getId().version() == 7)
            .map(
                r ->
                    new Timed(
                        r.getId(),
                        CreationTimes.creationInstant(r.getId(), r.getTransactionDate())))
            .sorted(Comparator.comparing(Timed::at))
            .toList();
    Set<UUID> bulkIds = new HashSet<>();
    int start = 0;
    for (int i = 1; i <= timed.size(); i++) {
      boolean runEnds =
          i == timed.size()
              || Duration.between(timed.get(i - 1).at(), timed.get(i).at()).compareTo(BULK_GAP) > 0;
      if (!runEnds) continue;
      if (i - start >= BULK_MIN_RUN) {
        for (int k = start; k < i; k++) bulkIds.add(timed.get(k).id());
      }
      start = i;
    }
    return bulkIds;
  }

  private record Timed(UUID id, Instant at) {}

  private static LocalDate monday(LocalDate date) {
    return date.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY));
  }
}
