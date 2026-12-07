package dev.busato.FinanceWebApp.backend.openbanking;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import dev.busato.FinanceWebApp.backend.model.BankAccountLink;
import dev.busato.FinanceWebApp.backend.model.BankConnection;
import dev.busato.FinanceWebApp.backend.model.BankRule;
import dev.busato.FinanceWebApp.backend.model.BankRuleDirection;
import dev.busato.FinanceWebApp.backend.model.ImportedBankTransaction;
import dev.busato.FinanceWebApp.backend.model.Notification.NotificationType;
import dev.busato.FinanceWebApp.backend.model.Subscription;
import dev.busato.FinanceWebApp.backend.model.Tag;
import dev.busato.FinanceWebApp.backend.model.Transaction;
import dev.busato.FinanceWebApp.backend.model.User;
import dev.busato.FinanceWebApp.backend.model.Wallet;
import dev.busato.FinanceWebApp.backend.model.WalletAccess;
import dev.busato.FinanceWebApp.backend.openbanking.BankSyncService.SyncResult;
import dev.busato.FinanceWebApp.backend.openbanking.EbDtos.EbTransaction;
import dev.busato.FinanceWebApp.backend.openbanking.EbDtos.EbTransactionPage;
import dev.busato.FinanceWebApp.backend.push.WalletActivityEvent;
import dev.busato.FinanceWebApp.backend.repository.BankConnectionRepository;
import dev.busato.FinanceWebApp.backend.repository.BankRuleRepository;
import dev.busato.FinanceWebApp.backend.repository.ImportedBankTransactionRepository;
import dev.busato.FinanceWebApp.backend.repository.SubscriptionRepository;
import dev.busato.FinanceWebApp.backend.repository.TagRepository;
import dev.busato.FinanceWebApp.backend.repository.TransactionRepository;
import dev.busato.FinanceWebApp.backend.repository.UserRepository;
import dev.busato.FinanceWebApp.backend.repository.WalletAccessRepository;
import dev.busato.FinanceWebApp.backend.repository.WalletRepository;
import dev.busato.FinanceWebApp.backend.service.ExchangeRateService;
import dev.busato.FinanceWebApp.backend.service.NotificationService;
import dev.busato.FinanceWebApp.backend.service.R2StorageService;
import dev.busato.FinanceWebApp.backend.service.SendEmailService;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.event.ApplicationEvents;
import org.springframework.test.context.event.RecordApplicationEvents;
import org.springframework.transaction.annotation.Transactional;

@SpringBootTest
@ActiveProfiles("test")
@Transactional
@RecordApplicationEvents
class BankSyncServiceTest {

  static final Instant NOW = Instant.parse("2026-10-27T10:00:00Z");
  static final LocalDate DAY = LocalDate.of(2026, 10, 20);

  @TestConfiguration
  static class FixedClock {
    @Bean
    @Primary
    Clock fixedClock() {
      return Clock.fixed(NOW, ZoneOffset.UTC);
    }
  }

  @MockitoBean EnableBankingClient client;
  @MockitoBean ExchangeRateService exchangeRateService;
  @MockitoBean SendEmailService sendEmailService;
  @MockitoBean R2StorageService r2StorageService;
  @MockitoBean NotificationService notificationService;

  @Autowired BankSyncService service;
  @Autowired ApplicationEvents events;
  @Autowired UserRepository userRepository;
  @Autowired WalletRepository walletRepository;
  @Autowired WalletAccessRepository walletAccessRepository;
  @Autowired BankConnectionRepository connectionRepository;
  @Autowired ImportedBankTransactionRepository ledgerRepository;
  @Autowired TransactionRepository transactionRepository;
  @Autowired TagRepository tagRepository;
  @Autowired SubscriptionRepository subscriptionRepository;
  @Autowired BankRuleRepository bankRuleRepository;

  User owner;
  Wallet wallet;
  WalletAccess access;
  BankConnection conn;
  BankAccountLink link;

  @BeforeEach
  void setUp() {
    owner = new User();
    owner.setUsername("bank-owner@example.com");
    owner.setEmail("bank-owner@example.com");
    owner.setPassword("password");
    owner.setRole(User.Role.USER);
    owner.setOpenBankingEnabled(true);
    owner = userRepository.save(owner);

    wallet = new Wallet();
    wallet.setName("Bank wallet");
    wallet.setCurrency("EUR");
    wallet = walletRepository.save(wallet);

    access = new WalletAccess();
    access.setId(new WalletAccess.WalletAccessId(owner.getId(), wallet.getId()));
    access.setRole(WalletAccess.WalletRole.OWNER);
    access.setStatus(WalletAccess.InvitationStatus.ACCEPTED);
    access.setUser(owner);
    access.setWallet(wallet);
    access = walletAccessRepository.save(access);

    conn =
        BankConnection.builder()
            .wallet(wallet)
            .createdBy(owner)
            .aspspName("Test Bank")
            .aspspCountry("IT")
            .sessionId("sess-1")
            .state(UUID.randomUUID().toString())
            .validUntil(NOW.plus(Duration.ofDays(90)))
            .importFrom(LocalDate.of(2026, 10, 1))
            .status(BankConnection.Status.ACTIVE)
            .build();
    link =
        BankAccountLink.builder()
            .connection(conn)
            .accountUid("acc-1")
            .displayName("Main")
            .currency("EUR")
            .importFrom(LocalDate.of(2026, 10, 1))
            .build();
    conn.getAccounts().add(link);
    conn = connectionRepository.save(conn);
    link = conn.getAccounts().get(0);
  }

  static EbTransaction row(String ref, String amount, String currency, String debtor) {
    return new EbTransaction(
        ref,
        null,
        new BigDecimal(amount),
        currency,
        "DBIT",
        "BOOK",
        DAY,
        DAY,
        "Shop",
        debtor,
        List.of("Groceries"));
  }

  void bankReturns(EbTransaction... rows) {
    when(client.getTransactions(eq("acc-1"), any(), isNull(), any()))
        .thenReturn(new EbTransactionPage(List.of(rows), null));
  }

  List<Transaction> walletTxs() {
    return transactionRepository.getAllByWalletId(wallet.getId());
  }

  @Test
  void upgradesLegacyReviewTagToPlaceholder() {
    Tag legacy =
        tagRepository.save(Tag.builder().name("To categorize").wallet(wallet).icon("bank").build());

    assertThat(tagRepository.upgradeLegacyPlaceholders("To categorize", "To categorise"))
        .isEqualTo(1);

    Tag upgraded = tagRepository.findById(legacy.getId()).orElseThrow();
    assertThat(upgraded.getName()).isEqualTo("To categorise");
    assertThat(upgraded.isPlaceholder()).isTrue();
    assertThat(tagRepository.upgradeLegacyPlaceholders("To categorize", "To categorise")).isZero();
  }

  @Test
  void importsBookedRowsUntagged() {
    bankReturns(row("r1", "12.50", "EUR", null), row("r2", "3.00", "EUR", null));

    SyncResult res = service.syncConnection(conn, null);

    assertThat(res.imported()).isEqualTo(2);
    assertThat(res.status()).isEqualTo(BankConnection.Status.ACTIVE);
    List<Transaction> txs = walletTxs();
    assertThat(txs).hasSize(2);
    assertThat(txs)
        .allSatisfy(
            t -> {
              assertThat(t.getTag().getName()).isEqualTo("To categorise");
              assertThat(t.getTag().isPlaceholder()).isTrue();
              assertThat(t.isImported()).isTrue();
              assertThat(t.isNeedsReview()).isTrue();
            });
    assertThat(tagRepository.getTagsByWalletIdAndPlaceholderFalse(wallet.getId())).isEmpty();
    assertThat(ledgerRepository.findExternalIdsByLinkId(link.getId())).hasSize(2);
    assertThat(link.getImportedCount()).isEqualTo(2);
    assertThat(link.getLastSyncedAt()).isEqualTo(NOW);
    // first sync starts from importFrom
    verify(client).getTransactions("acc-1", LocalDate.of(2026, 10, 1), null, null);
  }

  @Test
  void pagesAreCollectedAndResyncLooksBackFiveDays() {
    when(client.getTransactions(eq("acc-1"), any(), isNull(), any()))
        .thenReturn(new EbTransactionPage(List.of(row("r1", "1.00", "EUR", null)), "ck"));
    when(client.getTransactions(eq("acc-1"), any(), eq("ck"), any()))
        .thenReturn(new EbTransactionPage(List.of(row("r2", "2.00", "EUR", null)), null));

    assertThat(service.syncConnection(conn, null).imported()).isEqualTo(2);
    service.syncConnection(conn, null);

    verify(client).getTransactions("acc-1", LocalDate.of(2026, 10, 22), null, null);
  }

  @Test
  void newImportsAfterTheBackfillPublishOneEventEach() {
    bankReturns(row("r1", "12.50", "EUR", null));
    service.syncConnection(conn, null);
    assertThat(events.stream(WalletActivityEvent.class)).isEmpty(); // backfill stays silent

    bankReturns(row("r1", "12.50", "EUR", null), row("r2", "3.00", "EUR", null));
    service.syncConnection(conn, null);

    Transaction r2 =
        walletTxs().stream()
            .filter(t -> t.getAmount().compareTo(new BigDecimal("3.00")) == 0)
            .findFirst()
            .orElseThrow();
    assertThat(events.stream(WalletActivityEvent.class))
        .singleElement()
        .satisfies(
            e -> {
              assertThat(e.type()).isEqualTo(NotificationType.BANK_TRANSACTION_IMPORTED);
              assertThat(e.walletId()).isEqualTo(wallet.getId());
              assertThat(e.entityId()).isEqualTo(r2.getId());
              assertThat(e.actorId()).isNull();
            });
  }

  @Test
  void syncTwiceImportsOnce() {
    bankReturns(row("r1", "12.50", "EUR", null), row("r2", "3.00", "EUR", null));

    service.syncConnection(conn, null);
    SyncResult second = service.syncConnection(conn, null);

    assertThat(second.imported()).isZero();
    assertThat(walletTxs()).hasSize(2);
  }

  @Test
  void deletedImportNotRecreated() {
    bankReturns(row("r1", "12.50", "EUR", null), row("r2", "3.00", "EUR", null));
    service.syncConnection(conn, null);

    transactionRepository.delete(walletTxs().get(0));
    service.syncConnection(conn, null);

    assertThat(walletTxs()).hasSize(1);
  }

  @Test
  void identicalRowsSurviveResync() {
    bankReturns(row(null, "5.00", "EUR", "Bob"), row(null, "5.00", "EUR", "Bob"));

    service.syncConnection(conn, null);
    service.syncConnection(conn, null);

    assertThat(walletTxs()).hasSize(2);
  }

  @Test
  void foreignCurrencyConverted() {
    when(exchangeRateService.getRate("USD", "EUR")).thenReturn(Optional.of(new BigDecimal("0.9")));
    bankReturns(row("r1", "10", "USD", null));

    service.syncConnection(conn, null);

    Transaction t = walletTxs().get(0);
    assertThat(t.getAmount()).isEqualByComparingTo("9.00");
    assertThat(t.getOriginalAmount()).isEqualByComparingTo("10");
    assertThat(t.getOriginalCurrency()).isEqualTo("USD");
    assertThat(t.getExchangeValue()).isEqualByComparingTo("0.9");
  }

  @Test
  void expiredConsentMarksExpired() {
    when(client.getTransactions(any(), any(), any(), any()))
        .thenThrow(new EnableBankingException(401, "unauthorized"));

    assertThat(service.syncConnection(conn, null).status())
        .isEqualTo(BankConnection.Status.EXPIRED);
    assertThat(walletTxs()).isEmpty();
  }

  @Test
  void pastValidUntilMarksExpiredWithoutCallingBank() {
    conn.setValidUntil(NOW.minusSeconds(1));
    connectionRepository.save(conn);

    assertThat(service.syncConnection(conn, null).status())
        .isEqualTo(BankConnection.Status.EXPIRED);
    verify(client, never()).getTransactions(any(), any(), any(), any());
  }

  @Test
  void transientErrorKeepsActiveAndClientErrorMarksError() {
    when(client.getTransactions(any(), any(), any(), any()))
        .thenThrow(new EnableBankingException(503, "down"));
    SyncResult transientRes = service.syncConnection(conn, null);
    assertThat(transientRes.status()).isEqualTo(BankConnection.Status.ACTIVE);
    assertThat(connectionRepository.findById(conn.getId()).orElseThrow().getLastError())
        .isEqualTo("Bank temporarily unavailable");

    doThrow(new EnableBankingException(400, "bad"))
        .when(client)
        .getTransactions(any(), any(), any(), any());
    assertThat(service.syncConnection(conn, null).status()).isEqualTo(BankConnection.Status.ERROR);
    // fixed, non-identifying text: never the bank's message or the request path
    assertThat(connectionRepository.findById(conn.getId()).orElseThrow().getLastError())
        .isEqualTo("Bank rejected the request (HTTP 400)");
  }

  @Test
  void pausedWhenLinkerNotOwner() {
    access.setRole(WalletAccess.WalletRole.EDITOR);
    walletAccessRepository.save(access);

    assertThat(service.syncConnection(conn, null).status()).isEqualTo(BankConnection.Status.PAUSED);
    verify(client, never()).getTransactions(any(), any(), any(), any());
  }

  @Test
  void throttleSkipsRecentLinks() {
    link.setLastSyncedAt(NOW.minus(Duration.ofHours(1)));
    connectionRepository.save(conn);

    assertThat(service.syncWalletIfStale(wallet.getId(), owner.getId(), null)).isEmpty();
    verify(client, never()).getTransactions(any(), any(), any(), any());
  }

  @Test
  void staleWalletIsSynced() {
    link.setLastSyncedAt(NOW.minus(Duration.ofHours(3)));
    connectionRepository.save(conn);
    bankReturns(row("r1", "1.00", "EUR", null));

    List<SyncResult> res = service.syncWalletIfStale(wallet.getId(), owner.getId(), null);

    assertThat(res).singleElement().extracting(SyncResult::imported).isEqualTo(1);
  }

  void verifyOwnerNotified(int times) {
    verify(notificationService, times(times))
        .notifyUser(
            org.mockito.ArgumentMatchers.argThat(u -> u.getId().equals(owner.getId())),
            eq(NotificationType.BANK_CONNECTION),
            eq(wallet.getId()),
            any());
  }

  @Test
  void transitionsNotifyOwnersOnce() {
    conn.setValidUntil(NOW.minusSeconds(1));
    connectionRepository.save(conn);

    service.syncConnection(conn, null);
    service.syncConnection(conn, null); // already EXPIRED: no second transition

    verifyOwnerNotified(1);
  }

  @Test
  void clientErrorNotifiesButTransientDoesNot() {
    when(client.getTransactions(any(), any(), any(), any()))
        .thenThrow(new EnableBankingException(503, "down"));
    service.syncConnection(conn, null);
    verifyOwnerNotified(0);

    doThrow(new EnableBankingException(400, "bad"))
        .when(client)
        .getTransactions(any(), any(), any(), any());
    service.syncConnection(conn, null);
    verifyOwnerNotified(1);
  }

  @Test
  void onOpenTransitionNotifies() {
    access.setRole(WalletAccess.WalletRole.EDITOR);
    walletAccessRepository.save(access);
    User other = new User();
    other.setUsername("bank-coowner@example.com");
    other.setEmail("bank-coowner@example.com");
    other.setPassword("password");
    other = userRepository.save(other);
    WalletAccess co = new WalletAccess();
    co.setId(new WalletAccess.WalletAccessId(other.getId(), wallet.getId()));
    co.setRole(WalletAccess.WalletRole.OWNER);
    co.setStatus(WalletAccess.InvitationStatus.ACCEPTED);
    co.setUser(other);
    co.setWallet(wallet);
    walletAccessRepository.save(co);

    List<SyncResult> res = service.syncWalletIfStale(wallet.getId(), owner.getId(), null);

    assertThat(res)
        .singleElement()
        .extracting(SyncResult::status)
        .isEqualTo(BankConnection.Status.PAUSED);
    // the remaining (co-)owner is told; the demoted linker is no longer an owner
    UUID otherId = other.getId();
    verify(notificationService)
        .notifyUser(
            org.mockito.ArgumentMatchers.argThat(u -> u.getId().equals(otherId)),
            eq(NotificationType.BANK_CONNECTION),
            eq(wallet.getId()),
            any());
    verifyOwnerNotified(0);
  }

  @Test
  void onOpenSkipsOtherMembersAndFlaglessLinkers() {
    assertThat(service.syncWalletIfStale(wallet.getId(), UUID.randomUUID(), null)).isEmpty();
    owner.setOpenBankingEnabled(false);
    userRepository.save(owner);
    assertThat(service.syncWalletIfStale(wallet.getId(), owner.getId(), null)).isEmpty();
    verify(client, never()).getTransactions(any(), any(), any(), any());
    assertThat(connectionRepository.findById(conn.getId()).orElseThrow().getStatus())
        .isEqualTo(BankConnection.Status.ACTIVE);
  }

  @Test
  void missingRateSkipsRowUntilRateAvailable() {
    when(exchangeRateService.getRate("USD", "EUR")).thenReturn(Optional.empty());
    bankReturns(row("r1", "10", "USD", null), row("r2", "3.00", "EUR", null));

    assertThat(service.syncConnection(conn, null).imported()).isEqualTo(1);
    assertThat(ledgerRepository.findExternalIdsByLinkId(link.getId())).hasSize(1);
    // the sync still counts as done (no hourly re-polling); the skipped row's date is remembered
    assertThat(link.getLastSyncedAt()).isEqualTo(NOW);
    assertThat(link.getRetryFrom()).isEqualTo(DAY);

    when(exchangeRateService.getRate("USD", "EUR")).thenReturn(Optional.of(new BigDecimal("0.9")));
    assertThat(service.syncConnection(conn, null).imported()).isEqualTo(1);
    assertThat(walletTxs()).hasSize(2);
    assertThat(link.getRetryFrom()).isNull();
    // the retry reaches back past the 5-day lookback (10-22) to the skipped row's day
    verify(client).getTransactions("acc-1", LocalDate.of(2026, 10, 1), null, null);
    verify(client).getTransactions("acc-1", DAY, null, null);
  }

  @Test
  void skippedRowDoesNotMakeTheLinkDueAgain() {
    when(exchangeRateService.getRate("USD", "EUR")).thenReturn(Optional.empty());
    bankReturns(row("r1", "10", "USD", null));
    service.syncConnection(conn, null);

    assertThat(service.syncWalletIfStale(wallet.getId(), owner.getId(), null)).isEmpty();
    verify(client, times(1)).getTransactions(any(), any(), any(), any());
  }

  @Test
  void transientErrorBacksOffInsteadOfRetryingEveryTick() {
    when(client.getTransactions(any(), any(), any(), any()))
        .thenThrow(new EnableBankingException(503, "down"));
    service.syncConnection(conn, null);

    // the failed attempt counts for the throttle, but the window still starts where it was
    assertThat(link.getLastAttemptAt()).isEqualTo(NOW);
    assertThat(link.getLastSyncedAt()).isNull();
    assertThat(service.syncWalletIfStale(wallet.getId(), owner.getId(), null)).isEmpty();
    verify(client, times(1)).getTransactions(any(), any(), any(), any());
  }

  @Test
  void failedAlertDoesNotFailTheCommittedSync() {
    conn.setValidUntil(NOW.minusSeconds(1));
    connectionRepository.save(conn);
    doThrow(new RuntimeException("push down"))
        .when(notificationService)
        .notifyUser(any(), any(), any(), any());

    assertThat(service.syncConnection(conn, null).status())
        .isEqualTo(BankConnection.Status.EXPIRED);
    assertThat(connectionRepository.findById(conn.getId()).orElseThrow().getStatus())
        .isEqualTo(BankConnection.Status.EXPIRED);
  }

  // ==================== Subscription matching ====================

  static EbTransaction charge(String ref, String amount, String creditor, LocalDate date) {
    return new EbTransaction(
        ref, null, new BigDecimal(amount), "EUR", "DBIT", "BOOK", date, date, creditor, null, null);
  }

  Subscription sub(String name, String text, boolean bankDriven, LocalDate next) {
    Tag tag = tagRepository.save(Tag.builder().name(name + " tag").wallet(wallet).build());
    return subscriptionRepository.save(
        Subscription.builder()
            .wallet(wallet)
            .tag(tag)
            .name(name)
            .amount(new BigDecimal("12.99"))
            .originalAmount(new BigDecimal("12.99"))
            .originalCurrency("EUR")
            .type(Subscription.Type.EXPENSE)
            .status(Subscription.Status.ACTIVE)
            .startDate(LocalDate.of(2026, 9, 5))
            .nextExecutionDate(next)
            .frequencyType(Subscription.Frequency.MONTHLY)
            .frequencyInterval(1)
            .duration(Subscription.Duration.FOREVER)
            .bankRule(text == null ? null : rule(name, text))
            .bankDriven(bankDriven)
            .build());
  }

  BankRule rule(String name, String text) {
    return rule(name, text, null, null);
  }

  BankRule rule(String name, String text, Tag tag, String renameTo) {
    return bankRuleRepository.save(
        BankRule.builder()
            .wallet(wallet)
            .name(name)
            .matchText(text)
            .tag(tag)
            .renameTo(renameTo)
            .build());
  }

  Tag tag(String name) {
    return tagRepository.save(Tag.builder().name(name).wallet(wallet).build());
  }

  /** A subscription on an existing rule. */
  Subscription subOn(String name, BankRule rule, boolean bankDriven, LocalDate next) {
    Subscription s = sub(name, null, bankDriven, next);
    s.setBankRule(rule);
    return subscriptionRepository.save(s);
  }

  Transaction subTx(Subscription s, LocalDate date, boolean pending) {
    return transactionRepository.save(
        Transaction.builder()
            .wallet(wallet)
            .subscription(s)
            .tag(s.getTag())
            .name(s.getTag().getName())
            .amount(pending ? BigDecimal.ZERO : new BigDecimal("12.99"))
            .originalAmount(pending ? BigDecimal.ZERO : new BigDecimal("12.99"))
            .originalCurrency("EUR")
            .amountPending(pending)
            .type(Transaction.Type.EXPENSE)
            .notes("Recurring: " + s.getTag().getName() + " (#1)")
            .transactionDate(date)
            .build());
  }

  ImportedBankTransaction ledger(String ref) {
    return ledgerRepository.findAll().stream()
        .filter(l -> l.getExternalId().equals(ref))
        .findFirst()
        .orElseThrow();
  }

  /** Marks the first sync as done so later imports notify. */
  void afterBackfill() {
    link.setLastSyncedAt(NOW.minus(Duration.ofDays(1)));
  }

  @Test
  void noRule_importsToCategorise() {
    sub("Netflix", null, false, LocalDate.of(2026, 11, 5));
    bankReturns(charge("r1", "12.99", "NETFLIX.COM", DAY));
    service.syncConnection(conn, null);
    assertThat(walletTxs()).singleElement().satisfies(t -> assertThat(t.isNeedsReview()).isTrue());
  }

  @Test
  void collision_importsWithCollisionNote() {
    afterBackfill();
    sub("Netflix", "NETFLIX", false, LocalDate.of(2026, 11, 5));
    sub("Netflix Family", "netflix.com", false, LocalDate.of(2026, 11, 5));
    bankReturns(charge("r1", "12.99", "NETFLIX.COM", DAY));

    service.syncConnection(conn, null);

    Transaction t = walletTxs().get(0);
    assertThat(walletTxs()).hasSize(1);
    assertThat(t.isNeedsReview()).isTrue();
    assertThat(t.getTag().getName()).isEqualTo("To categorise");
    assertThat(t.getNotes())
        .isEqualTo("Collision: matches Netflix, Netflix Family; From OpenBanking");
    assertThat(events.stream(WalletActivityEvent.class))
        .singleElement()
        .satisfies(e -> assertThat(e.type()).isEqualTo(NotificationType.BANK_TRANSACTION_IMPORTED));
  }

  @Test
  void scheduled_absorbsTxWithinWindow() {
    afterBackfill();
    Subscription s = sub("Netflix", "netflix", false, LocalDate.of(2026, 11, 19));
    Transaction own = subTx(s, DAY.minusDays(1), false);
    bankReturns(charge("r1", "12.99", "NETFLIX.COM", DAY));

    SyncResult res = service.syncConnection(conn, null);

    assertThat(res.imported()).isZero();
    assertThat(walletTxs())
        .singleElement()
        .satisfies(t -> assertThat(t.getId()).isEqualTo(own.getId()));
    assertThat(own.getNotes()).isEqualTo("Recurring: Netflix tag (#1); From OpenBanking");
    assertThat(ledger("r1").getMatchedTransactionId()).isEqualTo(own.getId());
    assertThat(events.stream(WalletActivityEvent.class)).isEmpty();
  }

  @Test
  void scheduled_fillsPendingAmount() {
    Subscription s = sub("Netflix", "netflix", false, LocalDate.of(2026, 11, 19));
    Transaction own = subTx(s, DAY, true);
    bankReturns(charge("r1", "13.49", "NETFLIX.COM", DAY));

    service.syncConnection(conn, null);

    assertThat(own.isAmountPending()).isFalse();
    assertThat(own.getAmount()).isEqualByComparingTo("13.49");
    assertThat(own.getOriginalAmount()).isEqualByComparingTo("13.49");
  }

  @Test
  void scheduled_bankBeforeCron_runsOccurrenceEarly() {
    Subscription s = sub("Netflix", "netflix", false, DAY.plusDays(2));
    bankReturns(charge("r1", "12.99", "NETFLIX.COM", DAY));

    service.syncConnection(conn, null);

    assertThat(walletTxs())
        .singleElement()
        .satisfies(
            t -> {
              assertThat(t.getSubscription().getId()).isEqualTo(s.getId());
              assertThat(t.getTransactionDate()).isEqualTo(DAY.plusDays(2));
              assertThat(t.getNotes()).isEqualTo("Recurring: Netflix tag (#1); From OpenBanking");
              assertThat(ledger("r1").getMatchedTransactionId()).isEqualTo(t.getId());
            });
    assertThat(s.getNextExecutionDate()).isEqualTo(DAY.plusDays(2).plusMonths(1));
  }

  @Test
  void scheduled_offSchedule_possibleMatchNote() {
    subOn(
        "Netflix",
        rule("Netflix", "netflix", tag("Streaming"), "Netflix"),
        false,
        DAY.plusDays(20));
    bankReturns(charge("r1", "12.99", "NETFLIX.COM", DAY));

    service.syncConnection(conn, null);

    assertThat(walletTxs())
        .singleElement()
        .satisfies(
            t -> {
              assertThat(t.isNeedsReview()).isTrue();
              assertThat(t.getNotes())
                  .isEqualTo("Possible match: Netflix (off schedule); From OpenBanking");
              // The rule's own actions never apply on the subscription path.
              assertThat(t.getTag().getName()).isEqualTo("To categorise");
              assertThat(t.getName()).isEqualTo("NETFLIX.COM");
            });
  }

  @Test
  void secondRowInWindow_notAbsorbedTwice() {
    Subscription s = sub("Netflix", "netflix", false, DAY.plusDays(20));
    Transaction own = subTx(s, DAY, false);
    bankReturns(
        charge("r1", "12.99", "NETFLIX.COM", DAY), charge("r2", "12.99", "NETFLIX.COM", DAY));

    service.syncConnection(conn, null);

    assertThat(walletTxs()).hasSize(2);
    assertThat(ledger("r1").getMatchedTransactionId()).isEqualTo(own.getId());
    assertThat(ledger("r2").getMatchedTransactionId()).isNull();
  }

  @Test
  void resync_matchedRow_isIdempotent() {
    Subscription s = sub("Netflix", "netflix", false, DAY.plusDays(20));
    Transaction own = subTx(s, DAY, false);
    bankReturns(charge("r1", "12.99", "NETFLIX.COM", DAY));
    service.syncConnection(conn, null);
    service.syncConnection(conn, null);

    assertThat(walletTxs()).hasSize(1);
    assertThat(own.getNotes()).isEqualTo("Recurring: Netflix tag (#1); From OpenBanking");
  }

  @Test
  void pausedSub_notCandidate() {
    Subscription s = sub("Netflix", "netflix", false, DAY);
    s.setStatus(Subscription.Status.PAUSED);
    bankReturns(charge("r1", "12.99", "NETFLIX.COM", DAY));

    service.syncConnection(conn, null);

    assertThat(walletTxs())
        .singleElement()
        .satisfies(
            t -> {
              assertThat(t.isNeedsReview()).isTrue();
              assertThat(t.getSubscription()).isNull();
            });
  }

  @Test
  void bankDriven_createsExecution() {
    afterBackfill();
    Subscription s = sub("Netflix", "netflix", true, LocalDate.of(2026, 9, 5));
    bankReturns(charge("r1", "13.50", "NETFLIX.COM", DAY));

    SyncResult res = service.syncConnection(conn, null);

    assertThat(res.imported()).isZero();
    Transaction t = walletTxs().get(0);
    assertThat(walletTxs()).hasSize(1);
    assertThat(t.getNotes()).isEqualTo("Recurring: Netflix tag (#1); From OpenBanking");
    assertThat(t.getTag().getId()).isEqualTo(s.getTag().getId());
    assertThat(t.getTransactionDate()).isEqualTo(DAY);
    assertThat(t.getAmount()).isEqualByComparingTo("12.99");
    assertThat(t.isNeedsReview()).isFalse();
    assertThat(ledger("r1").getMatchedTransactionId()).isEqualTo(t.getId());
    assertThat(s.getExecutedTimes()).isEqualTo(1);
    assertThat(events.stream(WalletActivityEvent.class))
        .singleElement()
        .satisfies(e -> assertThat(e.type()).isEqualTo(NotificationType.RECURRING_EXECUTED));
  }

  @Test
  void bankDriven_firstBackfill_noPush() {
    sub("Netflix", "netflix", true, LocalDate.of(2026, 9, 5));
    bankReturns(charge("r1", "13.50", "NETFLIX.COM", DAY));
    service.syncConnection(conn, null);
    assertThat(walletTxs()).hasSize(1);
    assertThat(events.stream(WalletActivityEvent.class)).isEmpty();
  }

  @Test
  void bankDriven_afterUntil_unmatched() {
    Subscription s = sub("Netflix", "netflix", true, LocalDate.of(2026, 9, 5));
    s.setDuration(Subscription.Duration.UNTIL);
    s.setDurationUntil(DAY.minusDays(1));
    bankReturns(charge("r1", "13.50", "NETFLIX.COM", DAY));

    service.syncConnection(conn, null);

    assertThat(walletTxs()).singleElement().satisfies(t -> assertThat(t.isNeedsReview()).isTrue());
  }

  @Test
  void bankDriven_completesMidBatch_laterRowsUnmatched() {
    Subscription s = sub("Netflix", "netflix", true, LocalDate.of(2026, 9, 5));
    s.setDuration(Subscription.Duration.TIMES);
    s.setDurationTimes(1);
    bankReturns(
        charge("r1", "13.50", "NETFLIX.COM", DAY),
        charge("r2", "13.50", "NETFLIX.COM", DAY.plusDays(1)));

    service.syncConnection(conn, null);

    assertThat(s.getStatus()).isEqualTo(Subscription.Status.COMPLETED);
    assertThat(walletTxs()).hasSize(2);
    assertThat(walletTxs()).filteredOn(Transaction::isNeedsReview).hasSize(1);
  }

  @Test
  void refund_doesNotMatchExpenseSubscription() {
    Subscription s = sub("Netflix", "netflix", true, LocalDate.of(2026, 9, 5));
    bankReturns(
        new EbTransaction(
            "r1",
            null,
            new BigDecimal("12.99"),
            "EUR",
            "CRDT",
            "BOOK",
            DAY,
            DAY,
            null,
            "NETFLIX.COM",
            null));

    service.syncConnection(conn, null);

    assertThat(walletTxs())
        .singleElement()
        .satisfies(
            t -> {
              assertThat(t.getType()).isEqualTo(Transaction.Type.INCOME);
              assertThat(t.isNeedsReview()).isTrue();
            });
    assertThat(s.getExecutedTimes()).isZero();
  }

  // ==================== wallet bank rules (tag / rename) ====================

  static EbTransaction refund(String ref, String creditor) {
    return new EbTransaction(
        ref, null, new BigDecimal("12.99"), "EUR", "CRDT", "BOOK", DAY, DAY, null, creditor, null);
  }

  @Test
  void incomeRule_tagsCreditOnly_debitStaysToCategorise() {
    Tag food = tag("Food");
    BankRule r = rule("Top-up", "REVOLUT", food, null);
    r.setDirection(BankRuleDirection.INCOME);
    bankRuleRepository.save(r);
    bankReturns(charge("r1", "9.99", "REVOLUT", DAY), refund("r2", "REVOLUT"));

    service.syncConnection(conn, null);

    Transaction expense =
        walletTxs().stream().filter(t -> t.getType() == Transaction.Type.EXPENSE).findFirst().get();
    Transaction income =
        walletTxs().stream().filter(t -> t.getType() == Transaction.Type.INCOME).findFirst().get();
    assertThat(expense.getTag().getName()).isEqualTo("To categorise");
    assertThat(income.getTag()).isEqualTo(food);
  }

  @Test
  void twoRulesMatch_collisionNotesWithRuleNames() {
    Tag food = tag("Food");
    rule("Amazon", "AMZN", food, "Amazon");
    rule("Amazon Prime", "AMZN MKTP", food, null);
    bankReturns(charge("r1", "9.99", "AMZN MKTP IT*2K4", DAY));

    service.syncConnection(conn, null);

    Transaction t = walletTxs().get(0);
    assertThat(t.getNotes()).isEqualTo("Collision: matches Amazon, Amazon Prime; From OpenBanking");
    assertThat(t.getTag().getName()).isEqualTo("To categorise");
    assertThat(t.getName()).isEqualTo("AMZN MKTP IT*2K4");
    assertThat(t.isNeedsReview()).isTrue();
  }

  @Test
  void oneRuleTwoSubs_collisionNotesWithSubNames() {
    BankRule shared = rule("Streaming", "netflix");
    subOn("Netflix", shared, false, DAY.plusDays(20));
    subOn("Netflix Family", shared, false, DAY.plusDays(20));
    bankReturns(charge("r1", "12.99", "NETFLIX.COM", DAY));

    service.syncConnection(conn, null);

    assertThat(walletTxs())
        .singleElement()
        .satisfies(
            t ->
                assertThat(t.getNotes())
                    .isEqualTo("Collision: matches Netflix, Netflix Family; From OpenBanking"));
  }

  @Test
  void ruleWithTag_tagsAndIsNotToCategorise() {
    Tag food = tag("Food");
    rule("Supermarket", "ESSELUNGA", food, null);
    bankReturns(charge("r1", "42.10", "ESSELUNGA MILANO", DAY));

    service.syncConnection(conn, null);

    Transaction t = walletTxs().get(0);
    assertThat(t.getTag().getId()).isEqualTo(food.getId());
    assertThat(t.isNeedsReview()).isFalse();
    assertThat(t.isImported()).isTrue();
    assertThat(t.getName()).isEqualTo("ESSELUNGA MILANO");
  }

  @Test
  void ruleWithTag_recordsBankRuleId() {
    BankRule r = rule("Supermarket", "ESSELUNGA", tag("Food"), null);
    bankReturns(charge("r1", "42.10", "ESSELUNGA MILANO", DAY));

    service.syncConnection(conn, null);

    assertThat(walletTxs().get(0).getBankRuleId()).isEqualTo(r.getId());
  }

  @Test
  void subscriptionMatch_recordsBankRuleIdOnMatchedTransaction() {
    BankRule r = rule("Netflix", "netflix");
    Subscription s = subOn("Netflix", r, false, DAY.plusDays(20));
    Transaction own = subTx(s, DAY, false);
    bankReturns(charge("r1", "12.99", "NETFLIX.COM", DAY));

    service.syncConnection(conn, null);

    assertThat(transactionRepository.findById(own.getId()))
        .hasValueSatisfying(t -> assertThat(t.getBankRuleId()).isEqualTo(r.getId()));
  }

  @Test
  void twoRulesMatch_leavesBankRuleIdNull() {
    rule("Amazon", "AMZN", tag("Food"), "Amazon");
    rule("Amazon Prime", "AMZN MKTP", tag("Media"), null);
    bankReturns(charge("r1", "9.99", "AMZN MKTP IT*2K4", DAY));

    service.syncConnection(conn, null);

    assertThat(walletTxs().get(0).getBankRuleId()).isNull();
  }

  @Test
  void ruleWithClearName_emptiesNameAndKeepsBankName() {
    BankRule r = rule("Amazon", "AMZN", null, null);
    r.setClearName(true);
    bankRuleRepository.save(r);
    bankReturns(charge("r1", "9.99", "AMZN MKTP IT*2K4", DAY));

    service.syncConnection(conn, null);

    Transaction t = walletTxs().get(0);
    assertThat(t.getName()).isEmpty();
    assertThat(t.getNotes()).isEqualTo("Bank: AMZN MKTP IT*2K4");
    assertThat(t.getTag().getName()).isEqualTo("To categorise");
  }

  @Test
  void ruleWithClearName_winsOverRenameTo() {
    BankRule r = rule("Amazon", "AMZN", null, "Amazon");
    r.setClearName(true);
    bankRuleRepository.save(r);
    bankReturns(charge("r1", "9.99", "AMZN MKTP IT*2K4", DAY));

    service.syncConnection(conn, null);

    assertThat(walletTxs().get(0).getName()).isEmpty();
  }

  @Test
  void ruleWithRename_renamesAndKeepsBankName() {
    rule("Amazon", "AMZN", null, "Amazon");
    bankReturns(charge("r1", "9.99", "AMZN MKTP IT*2K4", DAY));

    service.syncConnection(conn, null);

    Transaction t = walletTxs().get(0);
    assertThat(t.getName()).isEqualTo("Amazon");
    assertThat(t.getNotes()).isEqualTo("Bank: AMZN MKTP IT*2K4");
    // No tag on the rule: still to categorise.
    assertThat(t.getTag().getName()).isEqualTo("To categorise");
    assertThat(t.isNeedsReview()).isTrue();
  }

  @Test
  void ruleWithoutActions_toCategorise() {
    rule("Netflix", "netflix");
    bankReturns(charge("r1", "12.99", "NETFLIX.COM", DAY));

    service.syncConnection(conn, null);

    Transaction t = walletTxs().get(0);
    assertThat(t.getTag().getName()).isEqualTo("To categorise");
    assertThat(t.getName()).isEqualTo("NETFLIX.COM");
    assertThat(t.getNotes()).isNull();
  }

  @Test
  void refundOnExpenseSubRule_appliesRuleTag() {
    Tag refunds = tag("Refunds");
    subOn("Netflix", rule("Netflix", "netflix", refunds, null), true, LocalDate.of(2026, 9, 5));
    bankReturns(refund("r1", "NETFLIX.COM"));

    service.syncConnection(conn, null);

    Transaction t = walletTxs().get(0);
    assertThat(t.getType()).isEqualTo(Transaction.Type.INCOME);
    assertThat(t.getTag().getId()).isEqualTo(refunds.getId());
    assertThat(t.getSubscription()).isNull();
  }

  @Test
  void pausedSubOnRule_appliesRuleActions() {
    Tag streaming = tag("Streaming");
    Subscription s = subOn("Netflix", rule("Netflix", "netflix", streaming, "Netflix"), false, DAY);
    s.setStatus(Subscription.Status.PAUSED);
    bankReturns(charge("r1", "12.99", "NETFLIX.COM", DAY));

    service.syncConnection(conn, null);

    Transaction t = walletTxs().get(0);
    assertThat(t.getTag().getId()).isEqualTo(streaming.getId());
    assertThat(t.getName()).isEqualTo("Netflix");
    assertThat(t.getSubscription()).isNull();
  }

  @Test
  void bankDrivenSubOnRuleWithRename_keepsRecurringNotes() {
    afterBackfill();
    Tag affitto = tag("Affitto");
    Subscription rent =
        subOn("Rent", rule("Rent", "LANDLORD", tag("Food"), "X"), true, LocalDate.of(2026, 9, 5));
    rent.setTag(affitto);
    bankReturns(charge("r1", "800.00", "BONIFICO LANDLORD SRL", DAY));

    service.syncConnection(conn, null);

    Transaction t = walletTxs().get(0);
    assertThat(walletTxs()).hasSize(1);
    assertThat(t.getNotes()).isEqualTo("Recurring: Affitto (#1); From OpenBanking");
    assertThat(t.getTag().getId()).isEqualTo(affitto.getId());
    assertThat(t.getName()).isNotEqualTo("X");
    assertThat(t.getSubscription().getId()).isEqualTo(rent.getId());
  }

  @Test
  void ruleTextEditedBetweenSyncs_usesNewText() {
    Tag food = tag("Food");
    BankRule r = rule("Shop", "OLDSHOP", food, null);
    bankReturns(charge("r1", "5.00", "NEWSHOP 1", DAY));
    service.syncConnection(conn, null);
    assertThat(walletTxs().get(0).getTag().getName()).isEqualTo("To categorise");

    r.setMatchText("NEWSHOP");
    bankRuleRepository.save(r);
    bankReturns(charge("r1", "5.00", "NEWSHOP 1", DAY), charge("r2", "6.00", "NEWSHOP 2", DAY));
    service.syncConnection(conn, null);

    assertThat(walletTxs())
        .filteredOn(t -> t.getName().equals("NEWSHOP 2"))
        .singleElement()
        .satisfies(t -> assertThat(t.getTag().getId()).isEqualTo(food.getId()));
  }

  @Test
  void reviewFirstRule_appliesTagAndNameButStaysToCategorise() {
    Tag food = tag("Food");
    BankRule r = rule("Supermarket", "ESSELUNGA", food, "Esselunga");
    r.setReviewFirst(true);
    bankRuleRepository.save(r);
    bankReturns(charge("r1", "42.10", "ESSELUNGA MILANO", DAY));

    service.syncConnection(conn, null);

    Transaction t = walletTxs().get(0);
    assertThat(t.getTag().getId()).isEqualTo(food.getId());
    assertThat(t.getName()).isEqualTo("Esselunga");
    assertThat(t.isNeedsReview()).isTrue();
  }

  private Transaction syncDateRule(boolean dateFromName, String bankName) {
    BankRule r = rule("Supermarket", "ESSELUNGA", tag("Food"), null);
    r.setDateFromName(dateFromName);
    bankRuleRepository.save(r);
    bankReturns(charge("r1", "12.30", bankName, DAY));
    service.syncConnection(conn, null);
    return walletTxs().get(0);
  }

  @Test
  void dateFromNameRule_usesPurchaseDateFromName() {
    Transaction t = syncDateRule(true, "PAGAMENTO POS DEL 17.10.2026 A ESSELUNGA");
    assertThat(t.getTransactionDate()).isEqualTo(DAY.minusDays(3));
    assertThat(t.getTag().getName()).isEqualTo("Food");
  }

  @Test
  void dateFromNameOff_keepsBookingDate() {
    assertThat(syncDateRule(false, "PAGAMENTO POS DEL 17.10.2026 A ESSELUNGA").getTransactionDate())
        .isEqualTo(DAY);
  }

  @Test
  void dateFromNameRule_implausibleDate_keepsBookingDate() {
    assertThat(syncDateRule(true, "PAGAMENTO POS DEL 25.10.2026 A ESSELUNGA").getTransactionDate())
        .isEqualTo(DAY);
  }

  /** A hand-entered (non-imported) transaction on the wallet. */
  Transaction manual(String amount, LocalDate date, Transaction.Type type, Tag tag) {
    return transactionRepository.save(
        Transaction.builder()
            .wallet(wallet)
            .tag(tag)
            .name("Manual")
            .amount(new BigDecimal(amount))
            .originalAmount(new BigDecimal(amount))
            .originalCurrency("EUR")
            .type(type)
            .transactionDate(date)
            .build());
  }

  @Test
  void manualDuplicate_mergedNotDuplicated() {
    afterBackfill();
    Transaction manual = manual("12.50", DAY, Transaction.Type.EXPENSE, null);
    bankReturns(charge("r1", "12.5", "NETFLIX.COM", DAY));

    SyncResult res = service.syncConnection(conn, null);

    assertThat(res.imported()).isZero();
    assertThat(walletTxs())
        .singleElement()
        .satisfies(t -> assertThat(t.getId()).isEqualTo(manual.getId()));
    Transaction merged = transactionRepository.findById(manual.getId()).orElseThrow();
    assertThat(merged.isImported()).isTrue();
    assertThat(merged.getName()).isEqualTo("Manual");
    assertThat(merged.getNotes()).isEqualTo("Bank: NETFLIX.COM");
    assertThat(ledger("r1").getMatchedTransactionId()).isEqualTo(manual.getId());
    assertThat(events.stream(WalletActivityEvent.class)).isEmpty();
  }

  @Test
  void differentAmountDateOrType_createsNewRow() {
    transactionRepository.save(
        Transaction.builder()
            .wallet(wallet)
            .name("A")
            .amount(new BigDecimal("12.51"))
            .originalAmount(new BigDecimal("12.51"))
            .originalCurrency("EUR")
            .type(Transaction.Type.EXPENSE)
            .transactionDate(DAY)
            .build());
    transactionRepository.save(
        Transaction.builder()
            .wallet(wallet)
            .name("B")
            .amount(new BigDecimal("12.50"))
            .originalAmount(new BigDecimal("12.50"))
            .originalCurrency("EUR")
            .type(Transaction.Type.EXPENSE)
            .transactionDate(DAY.plusDays(1))
            .build());
    transactionRepository.save(
        Transaction.builder()
            .wallet(wallet)
            .name("C")
            .amount(new BigDecimal("12.50"))
            .originalAmount(new BigDecimal("12.50"))
            .originalCurrency("EUR")
            .type(Transaction.Type.INCOME)
            .transactionDate(DAY)
            .build());
    bankReturns(charge("r1", "12.50", "NETFLIX.COM", DAY));

    service.syncConnection(conn, null);

    assertThat(walletTxs()).hasSize(4);
    assertThat(walletTxs().stream().filter(Transaction::isImported))
        .singleElement()
        .satisfies(t -> assertThat(t.getNotes()).isNull());
  }

  @Test
  void alreadyImportedRowIsNotACandidate() {
    Transaction old = manual("12.50", DAY, Transaction.Type.EXPENSE, null);
    old.setImported(true);
    transactionRepository.save(old);
    bankReturns(charge("r1", "12.50", "NETFLIX.COM", DAY));

    service.syncConnection(conn, null);

    assertThat(walletTxs()).hasSize(2);
  }

  @Test
  void twoCandidates_createsWithPossibleDuplicateNote() {
    Transaction a = manual("12.50", DAY, Transaction.Type.EXPENSE, null);
    Transaction b = manual("12.50", DAY, Transaction.Type.EXPENSE, null);
    bankReturns(charge("r1", "12.50", "NETFLIX.COM", DAY));

    service.syncConnection(conn, null);

    assertThat(walletTxs()).hasSize(3);
    assertThat(transactionRepository.findById(a.getId()).orElseThrow().isImported()).isFalse();
    assertThat(transactionRepository.findById(b.getId()).orElseThrow().isImported()).isFalse();
    assertThat(walletTxs().stream().filter(Transaction::isImported))
        .singleElement()
        .satisfies(
            t ->
                assertThat(t.getNotes())
                    .isEqualTo(
                        "Possible duplicate: 2 transactions on this day with the same amount"));
  }

  @Test
  void identicalBankRows_onlyOneMergesIntoManual() {
    afterBackfill();
    Transaction manual = manual("5.00", DAY, Transaction.Type.EXPENSE, null);
    bankReturns(charge("r1", "5.00", "BOB", DAY), charge("r2", "5.00", "BOB", DAY));

    service.syncConnection(conn, null);

    assertThat(walletTxs()).hasSize(2);
    assertThat(ledger("r1").getMatchedTransactionId()).isEqualTo(manual.getId());
    assertThat(ledger("r2").getMatchedTransactionId()).isNull();
    assertThat(walletTxs()).allSatisfy(t -> assertThat(t.isImported()).isTrue());
  }

  @Test
  void ruleMatch_mergesKeepingManualTagAndSetsRuleId() {
    afterBackfill();
    BankRule r = rule("Supermarket", "ESSELUNGA", tag("Food"), null);
    Tag groceries = tag("Groceries");
    Transaction manual = manual("42.10", DAY, Transaction.Type.EXPENSE, groceries);
    bankReturns(charge("r1", "42.10", "ESSELUNGA MILANO", DAY));

    service.syncConnection(conn, null);

    Transaction merged = transactionRepository.findById(manual.getId()).orElseThrow();
    assertThat(walletTxs()).hasSize(1);
    assertThat(merged.isImported()).isTrue();
    assertThat(merged.getTag().getId()).isEqualTo(groceries.getId());
    assertThat(merged.getBankRuleId()).isEqualTo(r.getId());
    assertThat(merged.getNotes()).isEqualTo("Bank: ESSELUNGA MILANO");
  }
}
