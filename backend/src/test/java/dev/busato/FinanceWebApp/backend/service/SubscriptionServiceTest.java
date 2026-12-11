package dev.busato.FinanceWebApp.backend.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

import dev.busato.FinanceWebApp.backend.dto.SubscriptionBulkResponse;
import dev.busato.FinanceWebApp.backend.dto.SubscriptionRequest;
import dev.busato.FinanceWebApp.backend.dto.SubscriptionResponse;
import dev.busato.FinanceWebApp.backend.dto.TagResponse;
import dev.busato.FinanceWebApp.backend.exceptions.StaleWriteException;
import dev.busato.FinanceWebApp.backend.mappers.SubscriptionMapper;
import dev.busato.FinanceWebApp.backend.mappers.TagMapper;
import dev.busato.FinanceWebApp.backend.model.BankRule;
import dev.busato.FinanceWebApp.backend.model.Notification;
import dev.busato.FinanceWebApp.backend.model.Subscription;
import dev.busato.FinanceWebApp.backend.model.Tag;
import dev.busato.FinanceWebApp.backend.model.Transaction;
import dev.busato.FinanceWebApp.backend.model.User;
import dev.busato.FinanceWebApp.backend.model.Wallet;
import dev.busato.FinanceWebApp.backend.push.WalletActivityEvent;
import dev.busato.FinanceWebApp.backend.repository.BankRuleRepository;
import dev.busato.FinanceWebApp.backend.repository.SubscriptionRepository;
import dev.busato.FinanceWebApp.backend.repository.TagRepository;
import dev.busato.FinanceWebApp.backend.repository.TransactionRepository;
import dev.busato.FinanceWebApp.backend.repository.UserRepository;
import dev.busato.FinanceWebApp.backend.repository.WalletRepository;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class SubscriptionServiceTest {

  @Mock private SubscriptionRepository subscriptionRepository;
  @Mock private BankRuleRepository bankRuleRepository;
  @Mock private WalletRepository walletRepository;
  @Mock private TagRepository tagRepository;
  @Mock private TransactionRepository transactionRepository;
  @Mock private SubscriptionMapper subscriptionMapper;
  @Mock private TagMapper tagMapper;
  @Mock private TagService tagService;
  @Mock private ExchangeRateService exchangeRateService;
  @Mock private UserRepository userRepository;
  @Mock private org.springframework.context.ApplicationEventPublisher eventPublisher;

  @Mock private Clock clock;

  @InjectMocks private SubscriptionService subscriptionService;

  private UUID walletId;
  private UUID userId;
  private Wallet mockWallet;

  @BeforeEach
  void setUp() {
    walletId = UUID.randomUUID();
    userId = UUID.randomUUID();
    mockWallet = new Wallet();
    mockWallet.setId(walletId);

    // Fix clock to 2024-02-15T12:00:00Z for tests (Leap year)
    Clock fixedClock = Clock.fixed(Instant.parse("2024-02-15T12:00:00Z"), ZoneId.of("UTC"));
    // Leniently mock clock because not all tests use it
    lenient().when(clock.instant()).thenReturn(fixedClock.instant());
    lenient().when(clock.getZone()).thenReturn(fixedClock.getZone());
  }

  @Test
  void createSubscription_ValidRequest_CreatesSubscriptionAndNextExecutionDate() {
    SubscriptionRequest request = SubscriptionRequest.builder().build();
    request.setName("Netflix");
    request.setAmount(new BigDecimal("15.99"));
    request.setType("EXPENSE");
    request.setFrequencyType("MONTHLY");
    request.setFrequencyInterval(1);
    request.setStartDate(LocalDate.of(2024, 2, 15));
    request.setDuration("FOREVER");

    when(walletRepository.findById(walletId)).thenReturn(Optional.of(mockWallet));
    when(subscriptionRepository.save(any(Subscription.class))).thenAnswer(i -> i.getArgument(0));

    SubscriptionResponse mockResponse = SubscriptionResponse.builder().build();
    when(subscriptionMapper.mapToResponse(any())).thenReturn(mockResponse);

    subscriptionService.createSubscription(request, walletId, userId);

    ArgumentCaptor<Subscription> captor = ArgumentCaptor.forClass(Subscription.class);
    verify(subscriptionRepository, atLeastOnce()).save(captor.capture());

    Subscription saved = captor.getValue();
    assertEquals("Netflix", saved.getName());
    assertEquals(LocalDate.of(2024, 3, 15), saved.getNextExecutionDate()); // 1 month from Feb 15
  }

  @Test
  void createSubscription_Active_PublishesCreatedEvent() {
    mockWallet.setName("Casa");
    mockWallet.setCurrency("EUR");
    SubscriptionRequest request = SubscriptionRequest.builder().build();
    request.setName("Netflix");
    request.setAmount(new BigDecimal("15.99"));
    request.setType("EXPENSE");
    request.setFrequencyType("MONTHLY");
    request.setFrequencyInterval(1);
    request.setStartDate(LocalDate.of(2024, 3, 15)); // future → not immediately due
    request.setDuration("FOREVER");
    when(walletRepository.findById(walletId)).thenReturn(Optional.of(mockWallet));
    when(subscriptionRepository.save(any(Subscription.class))).thenAnswer(i -> i.getArgument(0));
    when(subscriptionMapper.mapToResponse(any()))
        .thenReturn(SubscriptionResponse.builder().build());
    User actor = new User();
    actor.setId(userId);
    actor.setUsername("nicola");
    when(userRepository.findById(userId)).thenReturn(Optional.of(actor));

    subscriptionService.createSubscription(request, walletId, userId);

    ArgumentCaptor<WalletActivityEvent> captor = ArgumentCaptor.forClass(WalletActivityEvent.class);
    verify(eventPublisher).publishEvent(captor.capture());
    WalletActivityEvent e = captor.getValue();
    assertEquals(Notification.NotificationType.SUBSCRIPTION_CREATED, e.type());
    assertEquals("nicola", e.actorUsername());
    assertEquals("Casa", e.walletName());
  }

  @Test
  void createSubscription_Paused_PublishesNothing() {
    SubscriptionRequest request = SubscriptionRequest.builder().build();
    request.setName("Netflix");
    request.setAmount(new BigDecimal("15.99"));
    request.setType("EXPENSE");
    request.setFrequencyType("MONTHLY");
    request.setFrequencyInterval(1);
    request.setStartDate(LocalDate.of(2024, 3, 15));
    request.setDuration("FOREVER");
    request.setStatus("PAUSED");
    when(walletRepository.findById(walletId)).thenReturn(Optional.of(mockWallet));
    when(subscriptionRepository.save(any(Subscription.class))).thenAnswer(i -> i.getArgument(0));
    when(subscriptionMapper.mapToResponse(any()))
        .thenReturn(SubscriptionResponse.builder().build());

    subscriptionService.createSubscription(request, walletId, userId);

    verify(eventPublisher, never()).publishEvent(any());
  }

  @Test
  void processDueSubscriptions_ActiveDue_PublishesRecurringExecutedWithNullActor() {
    mockWallet.setName("Casa");
    mockWallet.setCurrency("EUR");
    Subscription sub =
        Subscription.builder()
            .wallet(mockWallet)
            .name("Netflix")
            .amount(new BigDecimal("9.99"))
            .originalAmount(new BigDecimal("9.99"))
            .type(Subscription.Type.EXPENSE)
            .status(Subscription.Status.ACTIVE)
            .frequencyType(Subscription.Frequency.MONTHLY)
            .frequencyInterval(1)
            .duration(Subscription.Duration.FOREVER)
            .startDate(LocalDate.of(2024, 1, 15))
            .nextExecutionDate(LocalDate.of(2024, 2, 15))
            .executedTimes(0)
            .build();
    when(subscriptionRepository.findAllByStatusInAndNextExecutionDateLessThanEqual(any(), any()))
        .thenReturn(List.of(sub));

    subscriptionService.processDueSubscriptions();

    ArgumentCaptor<WalletActivityEvent> captor = ArgumentCaptor.forClass(WalletActivityEvent.class);
    verify(eventPublisher).publishEvent(captor.capture());
    WalletActivityEvent e = captor.getValue();
    assertEquals(Notification.NotificationType.RECURRING_EXECUTED, e.type());
    assertNull(e.actorId());
    assertEquals("Netflix", e.entityName());
    assertEquals("Casa", e.walletName());
  }

  @Test
  void processDueSubscriptions_ReminderDue_PublishesRecurringExecutedWithNullAmount() {
    mockWallet.setName("Casa");
    mockWallet.setCurrency("EUR");
    Subscription sub =
        Subscription.builder()
            .wallet(mockWallet)
            .name("Electricity")
            .amountPending(true)
            .amount(BigDecimal.ZERO)
            .originalAmount(BigDecimal.ZERO)
            .type(Subscription.Type.EXPENSE)
            .status(Subscription.Status.ACTIVE)
            .frequencyType(Subscription.Frequency.MONTHLY)
            .frequencyInterval(1)
            .duration(Subscription.Duration.FOREVER)
            .startDate(LocalDate.of(2024, 1, 15))
            .nextExecutionDate(LocalDate.of(2024, 2, 15))
            .executedTimes(0)
            .build();
    when(subscriptionRepository.findAllByStatusInAndNextExecutionDateLessThanEqual(any(), any()))
        .thenReturn(List.of(sub));
    UUID txId = UUID.randomUUID();
    when(transactionRepository.save(any(Transaction.class)))
        .thenAnswer(
            inv -> {
              Transaction t = inv.getArgument(0);
              t.setId(txId);
              return t;
            });

    subscriptionService.processDueSubscriptions();

    ArgumentCaptor<WalletActivityEvent> captor = ArgumentCaptor.forClass(WalletActivityEvent.class);
    verify(eventPublisher).publishEvent(captor.capture());
    assertNull(captor.getValue().amount());
    assertEquals(txId, captor.getValue().entityId());
  }

  @Test
  void createSubscription_NoOriginalAmount_DefaultsToAmountOnSubscriptionAndGeneratedTransaction() {
    SubscriptionRequest request = SubscriptionRequest.builder().build();
    request.setName("Spotify");
    request.setAmount(new BigDecimal("9.99"));
    request.setType("EXPENSE");
    request.setFrequencyType("MONTHLY");
    request.setFrequencyInterval(1);
    // Start today (fixed clock): immediately due, so a transaction is generated on create —
    // the exact wallet-wizard scenario that used to insert a null original_amount.
    request.setStartDate(LocalDate.of(2024, 2, 15));
    request.setDuration("FOREVER");
    // originalAmount intentionally left null, as the wizard omits it.

    when(walletRepository.findById(walletId)).thenReturn(Optional.of(mockWallet));
    when(subscriptionRepository.save(any(Subscription.class))).thenAnswer(i -> i.getArgument(0));
    when(subscriptionMapper.mapToResponse(any()))
        .thenReturn(SubscriptionResponse.builder().build());

    subscriptionService.createSubscription(request, walletId, userId);

    ArgumentCaptor<Subscription> subCaptor = ArgumentCaptor.forClass(Subscription.class);
    verify(subscriptionRepository, atLeastOnce()).save(subCaptor.capture());
    assertEquals(
        0,
        new BigDecimal("9.99").compareTo(subCaptor.getValue().getOriginalAmount()),
        "originalAmount must default to amount when omitted");

    ArgumentCaptor<Transaction> txCaptor = ArgumentCaptor.forClass(Transaction.class);
    verify(transactionRepository).save(txCaptor.capture());
    assertNotNull(
        txCaptor.getValue().getOriginalAmount(),
        "generated transaction must not carry a null original_amount");
    assertEquals(0, new BigDecimal("9.99").compareTo(txCaptor.getValue().getOriginalAmount()));
  }

  @Test
  void createSubscription_NegativeAmount_ThrowsIllegalArgumentException() {
    SubscriptionRequest request = SubscriptionRequest.builder().build();
    request.setName("Netflix");
    request.setAmount(new BigDecimal("-15.99"));

    when(walletRepository.findById(walletId)).thenReturn(Optional.of(mockWallet));

    assertThrows(
        IllegalArgumentException.class,
        () -> subscriptionService.createSubscription(request, walletId, userId));
  }

  @Test
  void createSubscription_LeapYearEndOfMonth_CalculatesNextExecutionCorrectly() {
    SubscriptionRequest request = SubscriptionRequest.builder().build();
    request.setName("Test");
    request.setAmount(new BigDecimal("10.00"));
    request.setType("EXPENSE");
    request.setFrequencyType("MONTHLY");
    request.setFrequencyInterval(1);
    // Start date is Jan 31st, 2024 (Leap year)
    request.setStartDate(LocalDate.of(2024, 1, 31));
    request.setDuration("FOREVER");

    when(walletRepository.findById(walletId)).thenReturn(Optional.of(mockWallet));
    when(subscriptionRepository.save(any(Subscription.class))).thenAnswer(i -> i.getArgument(0));

    subscriptionService.createSubscription(request, walletId, userId);

    ArgumentCaptor<Subscription> captor = ArgumentCaptor.forClass(Subscription.class);
    verify(subscriptionRepository, atLeastOnce()).save(captor.capture());

    Subscription saved = captor.getValue();
    // Since Jan 31 + 1 month = Feb 29 (leap year)
    assertEquals(LocalDate.of(2024, 2, 29), saved.getNextExecutionDate());
  }

  @Test
  void createSubscription_LastWorkingDayOfMonth() {
    SubscriptionRequest request = SubscriptionRequest.builder().build();
    request.setName("Salary");
    request.setAmount(new BigDecimal("2000.00"));
    request.setType("INCOME");
    request.setFrequencyType("MONTHLY");
    request.setFrequencyInterval(1);
    request.setStartDate(LocalDate.of(2024, 2, 1)); // Feb 1, 2024
    request.setLastWorkingDayOfMonth(true);
    request.setDuration("FOREVER");

    when(walletRepository.findById(walletId)).thenReturn(Optional.of(mockWallet));
    when(subscriptionRepository.save(any(Subscription.class))).thenAnswer(i -> i.getArgument(0));

    subscriptionService.createSubscription(request, walletId, userId);

    ArgumentCaptor<Subscription> captor = ArgumentCaptor.forClass(Subscription.class);
    verify(subscriptionRepository, atLeastOnce()).save(captor.capture());

    Subscription saved = captor.getValue();
    // Last day of Feb 2024 is Feb 29 (Thursday) - so it's a working day
    assertEquals(LocalDate.of(2024, 2, 29), saved.getNextExecutionDate());
  }

  @Test
  void createSubscription_LastWorkingDayOfMonth_WeekendEdgeCase() {
    SubscriptionRequest request = SubscriptionRequest.builder().build();
    request.setName("Salary");
    request.setAmount(new BigDecimal("2000.00"));
    request.setType("INCOME");
    request.setFrequencyType("MONTHLY");
    request.setFrequencyInterval(1);
    request.setStartDate(LocalDate.of(2024, 3, 1)); // Mar 1, 2024
    request.setLastWorkingDayOfMonth(true);
    request.setDuration("FOREVER");

    when(walletRepository.findById(walletId)).thenReturn(Optional.of(mockWallet));
    when(subscriptionRepository.save(any(Subscription.class))).thenAnswer(i -> i.getArgument(0));

    subscriptionService.createSubscription(request, walletId, userId);

    ArgumentCaptor<Subscription> captor = ArgumentCaptor.forClass(Subscription.class);
    verify(subscriptionRepository, atLeastOnce()).save(captor.capture());

    Subscription saved = captor.getValue();
    // Last day of Mar 2024 is Mar 31 (Sunday), so last working day is Mar 29 (Friday)
    assertEquals(LocalDate.of(2024, 3, 29), saved.getNextExecutionDate());
  }

  @Test
  void processDueSubscriptions_ProcessesActiveSubscriptions() {
    Subscription sub = new Subscription();
    sub.setId(UUID.randomUUID());
    sub.setName("Test");
    sub.setAmount(new BigDecimal("10.00"));
    sub.setType(Subscription.Type.EXPENSE);
    sub.setStatus(Subscription.Status.ACTIVE);
    sub.setFrequencyType(Subscription.Frequency.MONTHLY);
    sub.setFrequencyInterval(1);
    sub.setStartDate(LocalDate.of(2024, 1, 15));
    sub.setNextExecutionDate(LocalDate.of(2024, 2, 15)); // Due today based on fixed clock
    sub.setDuration(Subscription.Duration.FOREVER);

    when(subscriptionRepository.findAllByStatusInAndNextExecutionDateLessThanEqual(
            anyList(), eq(LocalDate.of(2024, 2, 15))))
        .thenReturn(List.of(sub));

    subscriptionService.processDueSubscriptions();

    // Verifies that a transaction was created
    verify(transactionRepository, times(1)).save(any());
    // Verifies subscription was updated
    verify(subscriptionRepository, times(1)).save(sub);

    assertEquals(1, sub.getExecutedTimes());
    assertEquals(LocalDate.of(2024, 2, 15), sub.getLastExecutionDate());
    assertEquals(LocalDate.of(2024, 3, 15), sub.getNextExecutionDate());
  }

  @Test
  void processDueSubscriptions_NullOriginalAmount_GeneratedTransactionFallsBackToAmount() {
    Subscription sub = new Subscription();
    sub.setId(UUID.randomUUID());
    sub.setName("Test");
    sub.setAmount(new BigDecimal("10.00"));
    sub.setOriginalAmount(null); // legacy / edge data: must not crash the cron
    sub.setType(Subscription.Type.EXPENSE);
    sub.setStatus(Subscription.Status.ACTIVE);
    sub.setFrequencyType(Subscription.Frequency.MONTHLY);
    sub.setFrequencyInterval(1);
    sub.setStartDate(LocalDate.of(2024, 1, 15));
    sub.setNextExecutionDate(LocalDate.of(2024, 2, 15)); // Due today based on fixed clock
    sub.setDuration(Subscription.Duration.FOREVER);

    when(subscriptionRepository.findAllByStatusInAndNextExecutionDateLessThanEqual(
            anyList(), eq(LocalDate.of(2024, 2, 15))))
        .thenReturn(List.of(sub));

    subscriptionService.processDueSubscriptions();

    ArgumentCaptor<Transaction> txCaptor = ArgumentCaptor.forClass(Transaction.class);
    verify(transactionRepository).save(txCaptor.capture());
    assertNotNull(
        txCaptor.getValue().getOriginalAmount(),
        "generated transaction must not carry a null original_amount");
    assertEquals(0, new BigDecimal("10.00").compareTo(txCaptor.getValue().getOriginalAmount()));
  }

  @Test
  void processDueSubscriptions_GeneratedTransaction_UsesTagNameAndOmitsSubscriptionNameAndNotes() {
    Tag tag = new Tag();
    tag.setId(UUID.randomUUID());
    tag.setName("Streaming");

    Subscription sub = new Subscription();
    sub.setId(UUID.randomUUID());
    sub.setName("My Netflix Plan");
    sub.setNotes("Secret personal note");
    sub.setTag(tag);
    sub.setAmount(new BigDecimal("10.00"));
    sub.setType(Subscription.Type.EXPENSE);
    sub.setStatus(Subscription.Status.ACTIVE);
    sub.setFrequencyType(Subscription.Frequency.MONTHLY);
    sub.setFrequencyInterval(1);
    sub.setStartDate(LocalDate.of(2024, 1, 15));
    sub.setNextExecutionDate(LocalDate.of(2024, 2, 15));
    sub.setDuration(Subscription.Duration.FOREVER);

    when(subscriptionRepository.findAllByStatusInAndNextExecutionDateLessThanEqual(
            anyList(), eq(LocalDate.of(2024, 2, 15))))
        .thenReturn(List.of(sub));

    subscriptionService.processDueSubscriptions();

    ArgumentCaptor<Transaction> txCaptor = ArgumentCaptor.forClass(Transaction.class);
    verify(transactionRepository).save(txCaptor.capture());
    Transaction tx = txCaptor.getValue();

    // Name is the tag name, not the subscription name
    assertEquals("Streaming", tx.getName());
    // Recurrence marker uses the tag name and never leaks the subscription's custom name/notes
    assertTrue(tx.getNotes().contains("Streaming"));
    assertTrue(tx.getNotes().startsWith("Recurring: Streaming"));
    assertTrue(!tx.getNotes().contains("My Netflix Plan"));
    assertTrue(!tx.getNotes().contains("Secret personal note"));
  }

  @Test
  void processDueSubscriptions_GeneratedTransaction_TagNull_FallsBackToSubscriptionName() {
    Subscription sub = new Subscription();
    sub.setId(UUID.randomUUID());
    sub.setName("Untagged Sub");
    sub.setNotes("Private note");
    sub.setTag(null);
    sub.setAmount(new BigDecimal("10.00"));
    sub.setType(Subscription.Type.EXPENSE);
    sub.setStatus(Subscription.Status.ACTIVE);
    sub.setFrequencyType(Subscription.Frequency.MONTHLY);
    sub.setFrequencyInterval(1);
    sub.setStartDate(LocalDate.of(2024, 1, 15));
    sub.setNextExecutionDate(LocalDate.of(2024, 2, 15));
    // Use TIMES duration to also cover that branch of the notes format
    sub.setDuration(Subscription.Duration.TIMES);
    sub.setDurationTimes(3);

    when(subscriptionRepository.findAllByStatusInAndNextExecutionDateLessThanEqual(
            anyList(), eq(LocalDate.of(2024, 2, 15))))
        .thenReturn(List.of(sub));

    subscriptionService.processDueSubscriptions();

    ArgumentCaptor<Transaction> txCaptor = ArgumentCaptor.forClass(Transaction.class);
    verify(transactionRepository).save(txCaptor.capture());
    Transaction tx = txCaptor.getValue();

    // With no tag, name falls back to the subscription name
    assertEquals("Untagged Sub", tx.getName());
    assertEquals("Recurring: Untagged Sub (1 / 3)", tx.getNotes());
    // The subscription's free-text notes must never be appended
    assertTrue(!tx.getNotes().contains("Private note"));
  }

  private Subscription foreignSub(Wallet w) {
    Subscription sub = new Subscription();
    sub.setId(UUID.randomUUID());
    sub.setName("Foreign");
    sub.setWallet(w);
    sub.setType(Subscription.Type.EXPENSE);
    sub.setStatus(Subscription.Status.ACTIVE);
    sub.setFrequencyType(Subscription.Frequency.MONTHLY);
    sub.setFrequencyInterval(1);
    sub.setStartDate(LocalDate.of(2024, 1, 15));
    sub.setNextExecutionDate(LocalDate.of(2024, 2, 15));
    sub.setDuration(Subscription.Duration.FOREVER);
    sub.setOriginalCurrency("USD");
    sub.setOriginalAmount(new BigDecimal("100"));
    sub.setAmount(new BigDecimal("90.00"));
    sub.setExchangeValue(new BigDecimal("0.90"));
    return sub;
  }

  private Wallet eurWallet() {
    Wallet w = new Wallet();
    w.setId(walletId);
    w.setCurrency("EUR");
    return w;
  }

  @Test
  void processDueSubscriptions_ForeignAutoRate_RecomputesAmountWithLiveRate() {
    Subscription sub = foreignSub(eurWallet());
    sub.setAutoExchangeRate(true);

    when(subscriptionRepository.findAllByStatusInAndNextExecutionDateLessThanEqual(
            anyList(), eq(LocalDate.of(2024, 2, 15))))
        .thenReturn(List.of(sub));
    when(exchangeRateService.getRate("USD", "EUR")).thenReturn(Optional.of(new BigDecimal("0.85")));

    subscriptionService.processDueSubscriptions();

    ArgumentCaptor<Transaction> txCaptor = ArgumentCaptor.forClass(Transaction.class);
    verify(transactionRepository).save(txCaptor.capture());
    Transaction tx = txCaptor.getValue();
    assertEquals(new BigDecimal("85.00"), tx.getAmount()); // 100 * 0.85
    assertEquals(new BigDecimal("0.85"), tx.getExchangeValue());
  }

  @Test
  void processDueSubscriptions_ForeignAutoRate_FetchFails_FallsBackToStored() {
    Subscription sub = foreignSub(eurWallet());
    sub.setAutoExchangeRate(true);

    when(subscriptionRepository.findAllByStatusInAndNextExecutionDateLessThanEqual(
            anyList(), eq(LocalDate.of(2024, 2, 15))))
        .thenReturn(List.of(sub));
    when(exchangeRateService.getRate("USD", "EUR")).thenReturn(Optional.empty());

    subscriptionService.processDueSubscriptions();

    ArgumentCaptor<Transaction> txCaptor = ArgumentCaptor.forClass(Transaction.class);
    verify(transactionRepository).save(txCaptor.capture());
    Transaction tx = txCaptor.getValue();
    assertEquals(new BigDecimal("90.00"), tx.getAmount()); // stored fallback
    assertEquals(new BigDecimal("0.90"), tx.getExchangeValue());
  }

  @Test
  void processDueSubscriptions_ForeignFixedRate_UsesStoredWithoutFetching() {
    Subscription sub = foreignSub(eurWallet());
    sub.setAutoExchangeRate(false);

    when(subscriptionRepository.findAllByStatusInAndNextExecutionDateLessThanEqual(
            anyList(), eq(LocalDate.of(2024, 2, 15))))
        .thenReturn(List.of(sub));

    subscriptionService.processDueSubscriptions();

    verify(exchangeRateService, never()).getRate(any(), any());
    ArgumentCaptor<Transaction> txCaptor = ArgumentCaptor.forClass(Transaction.class);
    verify(transactionRepository).save(txCaptor.capture());
    assertEquals(new BigDecimal("90.00"), txCaptor.getValue().getAmount());
  }

  @Test
  void applyFastForward_JumpsToPresentCorrectly() {
    Subscription sub = new Subscription();
    sub.setId(UUID.randomUUID());
    sub.setName("Test");
    sub.setAmount(new BigDecimal("10.00"));
    sub.setType(Subscription.Type.EXPENSE);
    sub.setStatus(Subscription.Status.ACTIVE);
    sub.setFrequencyType(Subscription.Frequency.YEARLY);
    sub.setFrequencyInterval(1);
    // Start date is 10 years ago
    sub.setStartDate(LocalDate.of(2014, 2, 15));
    sub.setNextExecutionDate(LocalDate.of(2014, 2, 15));
    sub.setDuration(Subscription.Duration.FOREVER);

    // Put in due list
    when(subscriptionRepository.findAllByStatusInAndNextExecutionDateLessThanEqual(
            anyList(), eq(LocalDate.of(2024, 2, 15))))
        .thenReturn(List.of(sub));

    subscriptionService.processDueSubscriptions();

    // The execute logic should calculate next execution date after the current date using fast
    // forward
    assertEquals(LocalDate.of(2025, 2, 15), sub.getNextExecutionDate());
  }

  // ==================== createSubscription — edge cases ====================

  @Test
  void createSubscription_NameTooShort_ThrowsException() {
    SubscriptionRequest request = SubscriptionRequest.builder().build();
    request.setName("AB"); // < 3 chars
    request.setAmount(new BigDecimal("10.00"));

    when(walletRepository.findById(walletId)).thenReturn(Optional.of(mockWallet));

    assertThrows(
        IllegalArgumentException.class,
        () -> subscriptionService.createSubscription(request, walletId, userId));
  }

  @Test
  void createSubscription_NameTooLong_ThrowsException() {
    SubscriptionRequest request = SubscriptionRequest.builder().build();
    request.setName("A".repeat(41)); // > 40 chars
    request.setAmount(new BigDecimal("10.00"));

    when(walletRepository.findById(walletId)).thenReturn(Optional.of(mockWallet));

    assertThrows(
        IllegalArgumentException.class,
        () -> subscriptionService.createSubscription(request, walletId, userId));
  }

  @Test
  void createSubscription_TagNotFound_ThrowsTagNotFoundException() {
    SubscriptionRequest request = SubscriptionRequest.builder().build();
    request.setName("Netflix");
    request.setAmount(new BigDecimal("15.99"));
    request.setType("EXPENSE");
    request.setFrequencyType("MONTHLY");
    request.setFrequencyInterval(1);
    request.setDuration("FOREVER");
    request.setTag("NonExistentTag");

    when(walletRepository.findById(walletId)).thenReturn(Optional.of(mockWallet));
    when(tagRepository.findByNameIgnoreCaseAndWalletId("NonExistentTag", walletId))
        .thenReturn(Optional.empty());

    assertThrows(
        dev.busato.FinanceWebApp.backend.exceptions.TagNotFoundException.class,
        () -> subscriptionService.createSubscription(request, walletId, userId));
  }

  @Test
  void createSubscription_NullTag_CreatesWithNullTag() {
    SubscriptionRequest request = SubscriptionRequest.builder().build();
    request.setName("Netflix");
    request.setAmount(new BigDecimal("15.99"));
    request.setType("EXPENSE");
    request.setFrequencyType("MONTHLY");
    request.setFrequencyInterval(1);
    request.setStartDate(LocalDate.of(2024, 2, 15));
    request.setDuration("FOREVER");
    // tag is null

    when(walletRepository.findById(walletId)).thenReturn(Optional.of(mockWallet));
    when(subscriptionRepository.save(any(Subscription.class))).thenAnswer(i -> i.getArgument(0));
    when(subscriptionMapper.mapToResponse(any()))
        .thenReturn(SubscriptionResponse.builder().build());

    subscriptionService.createSubscription(request, walletId, userId);

    ArgumentCaptor<Subscription> captor = ArgumentCaptor.forClass(Subscription.class);
    verify(subscriptionRepository, atLeastOnce()).save(captor.capture());
    assertNull(captor.getValue().getTag());
  }

  @Test
  void createSubscription_NullStartDate_DefaultsToToday() {
    SubscriptionRequest request = SubscriptionRequest.builder().build();
    request.setName("Netflix");
    request.setAmount(new BigDecimal("15.99"));
    request.setType("EXPENSE");
    request.setFrequencyType("MONTHLY");
    request.setFrequencyInterval(1);
    request.setDuration("FOREVER");
    // startDate is null

    when(walletRepository.findById(walletId)).thenReturn(Optional.of(mockWallet));
    when(subscriptionRepository.save(any(Subscription.class))).thenAnswer(i -> i.getArgument(0));
    when(subscriptionMapper.mapToResponse(any()))
        .thenReturn(SubscriptionResponse.builder().build());

    subscriptionService.createSubscription(request, walletId, userId);

    ArgumentCaptor<Subscription> captor = ArgumentCaptor.forClass(Subscription.class);
    verify(subscriptionRepository, atLeastOnce()).save(captor.capture());
    assertEquals(LocalDate.of(2024, 2, 15), captor.getValue().getStartDate());
  }

  @Test
  void createSubscription_NextExecutionTodayOrPast_ExecutesImmediately() {
    SubscriptionRequest request = SubscriptionRequest.builder().build();
    request.setName("Netflix");
    request.setAmount(new BigDecimal("15.99"));
    request.setType("EXPENSE");
    request.setFrequencyType("MONTHLY");
    request.setFrequencyInterval(1);
    // Start date is in the past — nextExecution will be today or past
    request.setStartDate(LocalDate.of(2024, 1, 15));
    request.setDuration("FOREVER");

    when(walletRepository.findById(walletId)).thenReturn(Optional.of(mockWallet));
    when(subscriptionRepository.save(any(Subscription.class))).thenAnswer(i -> i.getArgument(0));
    when(subscriptionMapper.mapToResponse(any()))
        .thenReturn(SubscriptionResponse.builder().build());

    subscriptionService.createSubscription(request, walletId, userId);

    // Transaction created = immediate execution happened
    verify(transactionRepository).save(any());
  }

  @Test
  void createSubscription_WalletNotFound_ThrowsException() {
    SubscriptionRequest request = SubscriptionRequest.builder().build();
    request.setName("Netflix");
    request.setAmount(new BigDecimal("15.99"));

    when(walletRepository.findById(walletId)).thenReturn(Optional.empty());

    assertThrows(
        dev.busato.FinanceWebApp.backend.exceptions.WalletNotFoundException.class,
        () -> subscriptionService.createSubscription(request, walletId, userId));
  }

  // ==================== createSubscription — client-generated id (offline replay)
  // ====================

  @Test
  void createSubscription_withClientId_setsIdOnEntity() {
    UUID clientId = UUID.randomUUID();
    SubscriptionRequest request =
        SubscriptionRequest.builder()
            .id(clientId)
            .name("Netflix")
            .amount(new BigDecimal("15.99"))
            .type("EXPENSE")
            .frequencyType("MONTHLY")
            .frequencyInterval(1)
            .startDate(LocalDate.of(2024, 3, 15)) // Future date → no immediate execution
            .duration("FOREVER")
            .build();
    when(subscriptionRepository.existsByIdAndWalletId(clientId, walletId)).thenReturn(false);
    // Reuse the suite's existing happy-path stubbing for wallet lookup + save + mapper.
    when(walletRepository.findById(walletId)).thenReturn(Optional.of(mockWallet));
    when(subscriptionRepository.save(any(Subscription.class))).thenAnswer(i -> i.getArgument(0));
    when(subscriptionMapper.mapToResponse(any()))
        .thenReturn(SubscriptionResponse.builder().build());

    subscriptionService.createSubscription(request, walletId, userId);

    ArgumentCaptor<Subscription> captor = ArgumentCaptor.forClass(Subscription.class);
    verify(subscriptionRepository).save(captor.capture());
    assertEquals(clientId, captor.getValue().getId());
  }

  @Test
  void createSubscription_withExistingClientId_isIdempotentAndDoesNotSave() {
    UUID clientId = UUID.randomUUID();
    SubscriptionRequest request = SubscriptionRequest.builder().id(clientId).name("x").build();
    Subscription existing = Subscription.builder().id(clientId).build();
    when(subscriptionRepository.existsByIdAndWalletId(clientId, walletId)).thenReturn(true);
    when(subscriptionRepository.findById(clientId)).thenReturn(Optional.of(existing));

    subscriptionService.createSubscription(request, walletId, userId);

    verify(subscriptionRepository, never()).save(any());
    verify(subscriptionMapper).mapToResponse(existing);
  }

  // ==================== createSubscriptionsBulk (upsert) ====================

  @Test
  void createSubscriptionsBulk_ValidRows_CreatesAllAndReturnsResponses() {
    SubscriptionRequest r1 = SubscriptionRequest.builder().build();
    r1.setName("Netflix");
    r1.setAmount(new BigDecimal("15.99"));
    r1.setType("EXPENSE");
    r1.setFrequencyType("MONTHLY");
    r1.setFrequencyInterval(1);
    r1.setStartDate(LocalDate.of(2024, 3, 15)); // Future date → no immediate execution
    r1.setDuration("FOREVER");

    SubscriptionRequest r2 = SubscriptionRequest.builder().build();
    r2.setName("Spotify");
    r2.setAmount(new BigDecimal("9.99"));
    r2.setType("EXPENSE");
    r2.setFrequencyType("MONTHLY");
    r2.setFrequencyInterval(1);
    // Different start date so the (name|tag|startDate) dedup key does not collapse the two rows.
    r2.setStartDate(LocalDate.of(2024, 4, 15));
    r2.setDuration("FOREVER");

    when(walletRepository.findById(walletId)).thenReturn(Optional.of(mockWallet));
    when(tagRepository.getTagsByWalletId(walletId)).thenReturn(List.of());
    when(subscriptionRepository.findAllByWalletId(walletId)).thenReturn(List.of());
    when(subscriptionRepository.save(any(Subscription.class))).thenAnswer(i -> i.getArgument(0));
    when(subscriptionMapper.mapToResponse(any()))
        .thenReturn(SubscriptionResponse.builder().build());

    SubscriptionBulkResponse result =
        subscriptionService.createSubscriptionsBulk(List.of(r1, r2), walletId, userId);

    assertEquals(2, result.getCreated().size());
    assertEquals(0, result.getUpdated().size());
    assertEquals(0, result.getAutoCreatedTags().size());
    verify(subscriptionRepository, times(2)).save(any(Subscription.class));
  }

  @Test
  void createSubscriptionsBulk_EmptyList_ReturnsEmptyLists() {
    SubscriptionBulkResponse result =
        subscriptionService.createSubscriptionsBulk(List.of(), walletId, userId);

    assertEquals(0, result.getCreated().size());
    assertEquals(0, result.getUpdated().size());
    assertEquals(0, result.getAutoCreatedTags().size());
    verify(subscriptionRepository, never()).save(any());
  }

  @Test
  void createSubscriptionsBulk_InvalidRow_ThrowsRowPrefixedException() {
    SubscriptionRequest valid = SubscriptionRequest.builder().build();
    valid.setName("Netflix");
    valid.setAmount(new BigDecimal("15.99"));
    valid.setType("EXPENSE");
    valid.setFrequencyType("MONTHLY");
    valid.setFrequencyInterval(1);
    valid.setStartDate(LocalDate.of(2024, 3, 15));
    valid.setDuration("FOREVER");

    SubscriptionRequest invalid = SubscriptionRequest.builder().build();
    invalid.setName("Spotify");
    invalid.setAmount(new BigDecimal("-9.99")); // Invalid → rolls back the whole batch

    when(walletRepository.findById(walletId)).thenReturn(Optional.of(mockWallet));
    when(tagRepository.getTagsByWalletId(walletId)).thenReturn(List.of());
    when(subscriptionRepository.findAllByWalletId(walletId)).thenReturn(List.of());
    when(subscriptionRepository.save(any(Subscription.class))).thenAnswer(i -> i.getArgument(0));

    IllegalArgumentException ex =
        assertThrows(
            IllegalArgumentException.class,
            () ->
                subscriptionService.createSubscriptionsBulk(
                    List.of(valid, invalid), walletId, userId));

    assertTrue(ex.getMessage().startsWith("Row 1:"), ex.getMessage());
    assertTrue(ex.getMessage().contains("The amount cannot be negative."));
  }

  @Test
  void createSubscriptionsBulk_MissingTag_AutoCreatesTag() {
    SubscriptionRequest r = SubscriptionRequest.builder().build();
    r.setName("Netflix");
    r.setAmount(new BigDecimal("15.99"));
    r.setType("EXPENSE");
    r.setFrequencyType("MONTHLY");
    r.setFrequencyInterval(1);
    r.setStartDate(LocalDate.of(2024, 3, 15));
    r.setDuration("FOREVER");
    r.setTag("Streaming");

    when(walletRepository.findById(walletId)).thenReturn(Optional.of(mockWallet));
    when(tagRepository.getTagsByWalletId(walletId)).thenReturn(List.of());
    when(subscriptionRepository.findAllByWalletId(walletId)).thenReturn(List.of());
    when(subscriptionRepository.save(any(Subscription.class))).thenAnswer(i -> i.getArgument(0));
    when(subscriptionMapper.mapToResponse(any()))
        .thenReturn(SubscriptionResponse.builder().build());

    Tag streaming = new Tag();
    streaming.setName("Streaming");
    when(tagService.createTagFromImport("Streaming", "tag", "var(--color-app-green)", walletId))
        .thenReturn(streaming);
    when(tagMapper.mapToResponse(streaming))
        .thenReturn(TagResponse.builder().name("Streaming").build());

    SubscriptionBulkResponse result =
        subscriptionService.createSubscriptionsBulk(List.of(r), walletId, userId);

    assertEquals(1, result.getCreated().size());
    assertEquals(1, result.getAutoCreatedTags().size());
    verify(tagService).createTagFromImport("Streaming", "tag", "var(--color-app-green)", walletId);
  }

  @Test
  void createSubscriptionsBulk_DuplicateNameTagAndStartDate_UpdatesExisting() {
    Tag tag = new Tag();
    tag.setId(UUID.randomUUID());
    tag.setName("Rent");

    Subscription existing = new Subscription();
    existing.setId(UUID.randomUUID());
    existing.setName("Rent");
    existing.setAmount(new BigDecimal("500.00"));
    existing.setType(Subscription.Type.EXPENSE);
    existing.setTag(tag);
    existing.setStartDate(LocalDate.of(2024, 1, 1));
    existing.setFrequencyType(Subscription.Frequency.MONTHLY);
    existing.setFrequencyInterval(1);
    existing.setDuration(Subscription.Duration.FOREVER);
    existing.setStatus(Subscription.Status.ACTIVE);
    existing.setNextExecutionDate(LocalDate.of(2024, 2, 1));

    when(walletRepository.findById(walletId)).thenReturn(Optional.of(mockWallet));
    when(tagRepository.getTagsByWalletId(walletId)).thenReturn(List.of(tag));
    when(subscriptionRepository.findAllByWalletId(walletId)).thenReturn(List.of(existing));
    when(subscriptionRepository.save(any(Subscription.class))).thenAnswer(i -> i.getArgument(0));
    when(subscriptionMapper.mapToResponse(any()))
        .thenReturn(SubscriptionResponse.builder().build());

    // Same name + tag + start date as the existing subscription → overwrites its mutable fields.
    SubscriptionRequest row = SubscriptionRequest.builder().build();
    row.setName("Rent");
    row.setAmount(new BigDecimal("650.00"));
    row.setType("EXPENSE");
    row.setTag("Rent");
    row.setStartDate(LocalDate.of(2024, 1, 1));
    row.setFrequencyType("MONTHLY");
    row.setFrequencyInterval(1);
    row.setDuration("FOREVER");

    SubscriptionBulkResponse result =
        subscriptionService.createSubscriptionsBulk(List.of(row), walletId, userId);

    assertEquals(0, result.getCreated().size());
    assertEquals(1, result.getUpdated().size());
    assertEquals(0, result.getAutoCreatedTags().size());
    assertEquals(new BigDecimal("650.00"), existing.getAmount());
  }

  @Test
  void createSubscriptionsBulk_SameTagAndStartDate_DifferentName_CreatesSeparate() {
    Tag tag = new Tag();
    tag.setId(UUID.randomUUID());
    tag.setName("Rent");

    Subscription existing = new Subscription();
    existing.setId(UUID.randomUUID());
    existing.setName("Old Rent");
    existing.setAmount(new BigDecimal("500.00"));
    existing.setType(Subscription.Type.EXPENSE);
    existing.setTag(tag);
    existing.setStartDate(LocalDate.of(2024, 1, 1));
    existing.setFrequencyType(Subscription.Frequency.MONTHLY);
    existing.setFrequencyInterval(1);
    existing.setDuration(Subscription.Duration.FOREVER);
    existing.setStatus(Subscription.Status.ACTIVE);
    existing.setNextExecutionDate(LocalDate.of(2024, 2, 1));

    when(walletRepository.findById(walletId)).thenReturn(Optional.of(mockWallet));
    when(tagRepository.getTagsByWalletId(walletId)).thenReturn(List.of(tag));
    when(subscriptionRepository.findAllByWalletId(walletId)).thenReturn(List.of(existing));
    when(subscriptionRepository.save(any(Subscription.class))).thenAnswer(i -> i.getArgument(0));
    when(subscriptionMapper.mapToResponse(any()))
        .thenReturn(SubscriptionResponse.builder().build());

    // Same tag + start date but a DIFFERENT name → name is part of the dedup key, so this is a new
    // subscription, not an overwrite of the existing one.
    SubscriptionRequest row = SubscriptionRequest.builder().build();
    row.setName("New Rent");
    row.setAmount(new BigDecimal("650.00"));
    row.setType("EXPENSE");
    row.setTag("Rent");
    row.setStartDate(LocalDate.of(2024, 1, 1));
    row.setFrequencyType("MONTHLY");
    row.setFrequencyInterval(1);
    row.setDuration("FOREVER");

    SubscriptionBulkResponse result =
        subscriptionService.createSubscriptionsBulk(List.of(row), walletId, userId);

    assertEquals(1, result.getCreated().size());
    assertEquals(0, result.getUpdated().size());
    assertEquals("Old Rent", existing.getName()); // existing left untouched
  }

  // ==================== updateSubscription ====================

  @Test
  void updateSubscription_ValidUpdateWithRecalculation_RecalculatesNextDate() {
    Subscription existing = new Subscription();
    existing.setId(UUID.randomUUID());
    existing.setName("Netflix");
    existing.setAmount(new BigDecimal("15.99"));
    existing.setType(Subscription.Type.EXPENSE);
    existing.setFrequencyType(Subscription.Frequency.MONTHLY);
    existing.setFrequencyInterval(1);
    existing.setStartDate(LocalDate.of(2024, 1, 15));
    existing.setNextExecutionDate(LocalDate.of(2024, 2, 15));
    existing.setDuration(Subscription.Duration.FOREVER);
    existing.setStatus(Subscription.Status.ACTIVE);

    when(subscriptionRepository.findByIdAndWalletId(existing.getId(), walletId))
        .thenReturn(Optional.of(existing));
    when(subscriptionRepository.save(any())).thenAnswer(i -> i.getArgument(0));
    when(subscriptionMapper.mapToResponse(any()))
        .thenReturn(SubscriptionResponse.builder().build());

    SubscriptionRequest request = SubscriptionRequest.builder().build();
    request.setAmount(new BigDecimal("19.99"));
    request.setFrequencyType("WEEKLY"); // Changed frequency → triggers recalculation
    request.setFrequencyInterval(2);
    request.setDuration("FOREVER");

    SubscriptionResponse response =
        subscriptionService.updateSubscription(existing.getId(), request, walletId, userId);

    assertNotNull(response);
    verify(subscriptionRepository).save(existing);
  }

  @Test
  void updateSubscription_NotFound_ThrowsException() {
    UUID subId = UUID.randomUUID();
    when(subscriptionRepository.findByIdAndWalletId(subId, walletId)).thenReturn(Optional.empty());

    SubscriptionRequest request = SubscriptionRequest.builder().build();
    assertThrows(
        IllegalArgumentException.class,
        () -> subscriptionService.updateSubscription(subId, request, walletId, userId));
  }

  @Test
  void updateSubscription_NegativeAmount_ThrowsException() {
    Subscription existing = new Subscription();
    existing.setName("Netflix");
    existing.setFrequencyType(Subscription.Frequency.MONTHLY);
    existing.setFrequencyInterval(1);

    when(subscriptionRepository.findByIdAndWalletId(any(), eq(walletId)))
        .thenReturn(Optional.of(existing));

    SubscriptionRequest request = SubscriptionRequest.builder().build();
    request.setAmount(new BigDecimal("-5.00"));
    request.setDuration("FOREVER");

    assertThrows(
        IllegalArgumentException.class,
        () -> subscriptionService.updateSubscription(UUID.randomUUID(), request, walletId, userId));
  }

  // ==================== deleteSubscription ====================

  @Test
  void deleteSubscription_Found_DeletesIt() {
    UUID subId = UUID.randomUUID();
    Subscription sub = new Subscription();
    when(subscriptionRepository.findByIdAndWalletId(subId, walletId)).thenReturn(Optional.of(sub));

    subscriptionService.deleteSubscription(subId, walletId, userId, null);

    verify(subscriptionRepository).delete(sub);
  }

  @Test
  void deleteSubscription_NotFound_ThrowsException() {
    UUID subId = UUID.randomUUID();
    when(subscriptionRepository.findByIdAndWalletId(subId, walletId)).thenReturn(Optional.empty());

    assertThrows(
        IllegalArgumentException.class,
        () -> subscriptionService.deleteSubscription(subId, walletId, userId, null));
  }

  // ==================== baseUpdatedAt / Stale Write precondition ====================

  @Test
  void updateSubscription_staleBaseUpdatedAt_throwsStaleWrite() {
    UUID subId = UUID.randomUUID();
    Instant serverTime = Instant.parse("2026-07-08T10:00:00Z");
    Subscription existing = Subscription.builder().id(subId).updatedAt(serverTime).build();
    when(subscriptionRepository.findByIdAndWalletId(subId, walletId))
        .thenReturn(Optional.of(existing));

    SubscriptionRequest request =
        SubscriptionRequest.builder()
            .name("x")
            .baseUpdatedAt(serverTime.minusSeconds(60)) // older than the server row
            .build();

    assertThrows(
        StaleWriteException.class,
        () -> subscriptionService.updateSubscription(subId, request, walletId, userId));
    verify(subscriptionRepository, never()).save(any());
  }

  @Test
  void updateSubscription_nullBaseUpdatedAt_skipsPrecondition() {
    UUID subId = UUID.randomUUID();
    Instant serverTime = Instant.parse("2026-07-08T10:00:00Z");
    Subscription existing = Subscription.builder().id(subId).updatedAt(serverTime).build();
    when(subscriptionRepository.findByIdAndWalletId(subId, walletId))
        .thenReturn(Optional.of(existing));
    when(subscriptionRepository.save(any())).thenAnswer(i -> i.getArgument(0));
    when(subscriptionMapper.mapToResponse(any()))
        .thenReturn(SubscriptionResponse.builder().build());

    SubscriptionRequest request =
        SubscriptionRequest.builder().name("Updated Name").build(); // no baseUpdatedAt

    subscriptionService.updateSubscription(subId, request, walletId, userId);

    assertEquals("Updated Name", existing.getName());
    verify(subscriptionRepository).save(existing);
  }

  @Test
  void deleteSubscription_staleBaseUpdatedAt_throwsStaleWrite() {
    UUID subId = UUID.randomUUID();
    Instant serverTime = Instant.parse("2026-07-08T10:00:00Z");
    Subscription existing = Subscription.builder().id(subId).updatedAt(serverTime).build();
    when(subscriptionRepository.findByIdAndWalletId(subId, walletId))
        .thenReturn(Optional.of(existing));

    assertThrows(
        StaleWriteException.class,
        () ->
            subscriptionService.deleteSubscription(
                subId, walletId, userId, serverTime.minusSeconds(60)));
    verify(subscriptionRepository, never()).delete(any());
  }

  // ==================== executeSubscription — PAUSED status ====================

  @Test
  void processDueSubscriptions_PausedSubscription_AdvancesDateWithoutCreatingTransaction() {
    Subscription sub = new Subscription();
    sub.setId(UUID.randomUUID());
    sub.setName("Paused Sub");
    sub.setAmount(new BigDecimal("10.00"));
    sub.setType(Subscription.Type.EXPENSE);
    sub.setStatus(Subscription.Status.PAUSED);
    sub.setFrequencyType(Subscription.Frequency.MONTHLY);
    sub.setFrequencyInterval(1);
    sub.setStartDate(LocalDate.of(2024, 1, 15));
    sub.setNextExecutionDate(LocalDate.of(2024, 2, 15));
    sub.setDuration(Subscription.Duration.FOREVER);
    sub.setExecutedTimes(0);

    when(subscriptionRepository.findAllByStatusInAndNextExecutionDateLessThanEqual(
            anyList(), eq(LocalDate.of(2024, 2, 15))))
        .thenReturn(List.of(sub));

    subscriptionService.processDueSubscriptions();

    // Transaction should NOT be created for PAUSED
    verify(transactionRepository, never()).save(any());
    // But subscription should still be saved with next date advanced
    verify(subscriptionRepository).save(sub);
    assertEquals(0, sub.getExecutedTimes()); // Not incremented
    assertEquals(LocalDate.of(2024, 3, 15), sub.getNextExecutionDate());
  }

  // ==================== checkCompletion ====================

  @Test
  void processDueSubscriptions_DurationTimesReached_StatusBecomesCompleted() {
    Subscription sub = new Subscription();
    sub.setId(UUID.randomUUID());
    sub.setName("Limited Sub");
    sub.setAmount(new BigDecimal("10.00"));
    sub.setType(Subscription.Type.EXPENSE);
    sub.setStatus(Subscription.Status.ACTIVE);
    sub.setFrequencyType(Subscription.Frequency.MONTHLY);
    sub.setFrequencyInterval(1);
    sub.setStartDate(LocalDate.of(2024, 1, 15));
    sub.setNextExecutionDate(LocalDate.of(2024, 2, 15));
    sub.setDuration(Subscription.Duration.TIMES);
    sub.setDurationTimes(1); // Only 1 execution allowed
    sub.setExecutedTimes(0);

    when(subscriptionRepository.findAllByStatusInAndNextExecutionDateLessThanEqual(
            anyList(), eq(LocalDate.of(2024, 2, 15))))
        .thenReturn(List.of(sub));

    subscriptionService.processDueSubscriptions();

    assertEquals(Subscription.Status.COMPLETED, sub.getStatus());
    assertEquals(1, sub.getExecutedTimes());
  }

  @Test
  void processDueSubscriptions_DurationUntilPassed_StatusBecomesCompleted() {
    Subscription sub = new Subscription();
    sub.setId(UUID.randomUUID());
    sub.setName("Until Sub");
    sub.setAmount(new BigDecimal("10.00"));
    sub.setType(Subscription.Type.EXPENSE);
    sub.setStatus(Subscription.Status.ACTIVE);
    sub.setFrequencyType(Subscription.Frequency.MONTHLY);
    sub.setFrequencyInterval(1);
    sub.setStartDate(LocalDate.of(2024, 1, 15));
    sub.setNextExecutionDate(LocalDate.of(2024, 2, 15));
    sub.setDuration(Subscription.Duration.UNTIL);
    sub.setDurationUntil(LocalDate.of(2024, 2, 28)); // Expires before next execution (March 15)
    sub.setExecutedTimes(0);

    when(subscriptionRepository.findAllByStatusInAndNextExecutionDateLessThanEqual(
            anyList(), eq(LocalDate.of(2024, 2, 15))))
        .thenReturn(List.of(sub));

    subscriptionService.processDueSubscriptions();

    assertEquals(Subscription.Status.COMPLETED, sub.getStatus());
  }

  // ==================== applyMonthlyRules — monthlySpecificDay capping ====================

  @Test
  void createSubscription_MonthlySpecificDay31InFebruary_CapsToMaxDays() {
    SubscriptionRequest request = SubscriptionRequest.builder().build();
    request.setName("Monthly31");
    request.setAmount(new BigDecimal("100.00"));
    request.setType("EXPENSE");
    request.setFrequencyType("MONTHLY");
    request.setFrequencyInterval(1);
    request.setStartDate(LocalDate.of(2024, 1, 1));
    request.setMonthlySpecificDay(31);
    request.setDuration("FOREVER");

    when(walletRepository.findById(walletId)).thenReturn(Optional.of(mockWallet));
    when(subscriptionRepository.save(any(Subscription.class))).thenAnswer(i -> i.getArgument(0));
    when(subscriptionMapper.mapToResponse(any()))
        .thenReturn(SubscriptionResponse.builder().build());

    subscriptionService.createSubscription(request, walletId, userId);

    ArgumentCaptor<Subscription> captor = ArgumentCaptor.forClass(Subscription.class);
    verify(subscriptionRepository, atLeastOnce()).save(captor.capture());

    Subscription saved = captor.getValue();
    // Feb 2024 has 29 days (leap year), so 31 should be capped to 29
    assertEquals(LocalDate.of(2024, 2, 29), saved.getNextExecutionDate());
  }

  // ==================== advanced monthly rules ====================

  /** Creates a monthly subscription (clock fixed at 2024-02-15) and returns its next date. */
  private LocalDate nextDateFor(
      LocalDate start, java.util.function.Consumer<SubscriptionRequest> rule) {
    SubscriptionRequest request = SubscriptionRequest.builder().build();
    request.setName("Rule");
    request.setAmount(new BigDecimal("100.00"));
    request.setType("INCOME");
    request.setFrequencyType("MONTHLY");
    request.setFrequencyInterval(1);
    request.setStartDate(start);
    request.setDuration("FOREVER");
    rule.accept(request);

    lenient().when(walletRepository.findById(walletId)).thenReturn(Optional.of(mockWallet));
    lenient()
        .when(subscriptionRepository.save(any(Subscription.class)))
        .thenAnswer(i -> i.getArgument(0));
    lenient()
        .when(subscriptionMapper.mapToResponse(any()))
        .thenReturn(SubscriptionResponse.builder().build());

    subscriptionService.createSubscription(request, walletId, userId);

    ArgumentCaptor<Subscription> captor = ArgumentCaptor.forClass(Subscription.class);
    verify(subscriptionRepository, atLeastOnce()).save(captor.capture());
    return captor.getValue().getNextExecutionDate();
  }

  @Test
  void createSubscription_SecondTuesday_SkipsPastOccurrenceToNextMonth() {
    // Feb 13 is already past, so the next 2nd Tuesday is March 12
    assertEquals(
        LocalDate.of(2024, 3, 12),
        nextDateFor(
            LocalDate.of(2024, 2, 1),
            r -> {
              r.setMonthlyWeekday(DayOfWeek.TUESDAY);
              r.setMonthlyWeekdayOrdinal(2);
            }));
  }

  @Test
  void createSubscription_LastFriday() {
    assertEquals(
        LocalDate.of(2024, 2, 23),
        nextDateFor(
            LocalDate.of(2024, 2, 1),
            r -> {
              r.setMonthlyWeekday(DayOfWeek.FRIDAY);
              r.setMonthlyWeekdayOrdinal(-1);
            }));
  }

  @Test
  void createSubscription_SecondToLastDay() {
    // Feb 2024 has 29 days
    assertEquals(
        LocalDate.of(2024, 2, 28),
        nextDateFor(LocalDate.of(2024, 2, 1), r -> r.setMonthlySpecificDay(-2)));
  }

  @Test
  void createSubscription_LastWorkingDay_FutureStartSnapsToRule() {
    // March 31 2024 is a Sunday → Friday 29
    assertEquals(
        LocalDate.of(2024, 3, 29),
        nextDateFor(LocalDate.of(2024, 3, 1), r -> r.setMonthlyWorkingDay(-1)));
  }

  @Test
  void createSubscription_FirstWorkingDay_SkipsWeekend() {
    // June 1 2024 is a Saturday → Monday 3
    assertEquals(
        LocalDate.of(2024, 6, 3),
        nextDateFor(LocalDate.of(2024, 6, 1), r -> r.setMonthlyWorkingDay(1)));
  }

  @Test
  void createSubscription_RuleBeforeFutureStart_MovesToNextMonth() {
    // 1st Monday of March (4th) precedes the start date → April 1
    assertEquals(
        LocalDate.of(2024, 4, 1),
        nextDateFor(
            LocalDate.of(2024, 3, 20),
            r -> {
              r.setMonthlyWeekday(DayOfWeek.MONDAY);
              r.setMonthlyWeekdayOrdinal(1);
            }));
  }

  @Test
  void createSubscription_InvalidMonthlyRules_Throw() {
    LocalDate start = LocalDate.of(2024, 3, 1);
    assertThrows(
        IllegalArgumentException.class, () -> nextDateFor(start, r -> r.setMonthlySpecificDay(0)));
    assertThrows(
        IllegalArgumentException.class,
        () -> nextDateFor(start, r -> r.setMonthlySpecificDay(-29)));
    assertThrows(
        IllegalArgumentException.class, () -> nextDateFor(start, r -> r.setMonthlyWorkingDay(21)));
    assertThrows(
        IllegalArgumentException.class,
        () -> nextDateFor(start, r -> r.setMonthlyWeekday(DayOfWeek.MONDAY)));
    assertThrows(
        IllegalArgumentException.class,
        () ->
            nextDateFor(
                start,
                r -> {
                  r.setMonthlyWeekday(DayOfWeek.MONDAY);
                  r.setMonthlyWeekdayOrdinal(5);
                }));
  }

  @Test
  void updateSubscription_ChangingWeekdayRule_RecalculatesNextDate() {
    Subscription existing = baseMonthlySub();
    when(subscriptionRepository.findByIdAndWalletId(existing.getId(), walletId))
        .thenReturn(Optional.of(existing));
    when(subscriptionRepository.save(any())).thenAnswer(i -> i.getArgument(0));
    when(subscriptionMapper.mapToResponse(any()))
        .thenReturn(SubscriptionResponse.builder().build());

    SubscriptionRequest request = SubscriptionRequest.builder().build();
    request.setFrequencyType("MONTHLY");
    request.setFrequencyInterval(1);
    request.setDuration("FOREVER");
    request.setMonthlyWeekday(DayOfWeek.MONDAY);
    request.setMonthlyWeekdayOrdinal(-1);

    subscriptionService.updateSubscription(existing.getId(), request, walletId, userId);

    // Last Monday of February 2024 is the 26th
    assertEquals(LocalDate.of(2024, 2, 26), existing.getNextExecutionDate());
    assertEquals(DayOfWeek.MONDAY, existing.getMonthlyWeekday());
  }

  // ==================== reminder (amount-less) subscriptions ====================

  private Subscription baseMonthlySub() {
    return Subscription.builder()
        .id(UUID.randomUUID())
        .wallet(mockWallet)
        .name("Salary")
        .amount(new BigDecimal("100.00"))
        .originalAmount(new BigDecimal("100.00"))
        .type(Subscription.Type.INCOME)
        .status(Subscription.Status.ACTIVE)
        .startDate(LocalDate.of(2024, 1, 1))
        .nextExecutionDate(LocalDate.of(2024, 3, 1))
        .frequencyType(Subscription.Frequency.MONTHLY)
        .frequencyInterval(1)
        .duration(Subscription.Duration.FOREVER)
        .build();
  }

  @Test
  void createSubscription_Reminder_AllowsNullAmountAndZeroesStoredAmounts() {
    SubscriptionRequest request = SubscriptionRequest.builder().build();
    request.setName("Salary reminder");
    request.setAmountPending(true);
    request.setType("INCOME");
    request.setFrequencyType("MONTHLY");
    request.setFrequencyInterval(1);
    request.setStartDate(LocalDate.of(2024, 3, 1)); // future → no immediate execution
    request.setDuration("FOREVER");

    when(walletRepository.findById(walletId)).thenReturn(Optional.of(mockWallet));
    when(subscriptionRepository.save(any(Subscription.class))).thenAnswer(i -> i.getArgument(0));
    when(subscriptionMapper.mapToResponse(any()))
        .thenReturn(SubscriptionResponse.builder().build());

    subscriptionService.createSubscription(request, walletId, userId);

    ArgumentCaptor<Subscription> captor = ArgumentCaptor.forClass(Subscription.class);
    verify(subscriptionRepository, atLeastOnce()).save(captor.capture());
    Subscription saved = captor.getValue();
    assertTrue(saved.isAmountPending());
    assertEquals(0, BigDecimal.ZERO.compareTo(saved.getAmount()));
    assertEquals(0, BigDecimal.ZERO.compareTo(saved.getOriginalAmount()));
  }

  @Test
  void createSubscription_NoAmountAndNotReminder_Throws() {
    SubscriptionRequest request = SubscriptionRequest.builder().build();
    request.setName("Netflix");
    request.setType("EXPENSE");
    request.setFrequencyType("MONTHLY");
    request.setFrequencyInterval(1);
    request.setStartDate(LocalDate.of(2024, 3, 1));
    request.setDuration("FOREVER");

    when(walletRepository.findById(walletId)).thenReturn(Optional.of(mockWallet));

    assertThrows(
        IllegalArgumentException.class,
        () -> subscriptionService.createSubscription(request, walletId, userId));
  }

  @Test
  void updateSubscription_TurnReminderOn_ZeroesStoredAmounts() {
    Subscription existing = baseMonthlySub();
    when(subscriptionRepository.findByIdAndWalletId(existing.getId(), walletId))
        .thenReturn(Optional.of(existing));
    when(subscriptionRepository.save(any(Subscription.class))).thenAnswer(i -> i.getArgument(0));
    when(subscriptionMapper.mapToResponse(any()))
        .thenReturn(SubscriptionResponse.builder().build());

    SubscriptionRequest request = SubscriptionRequest.builder().build();
    request.setAmountPending(true);

    subscriptionService.updateSubscription(existing.getId(), request, walletId, userId);

    assertTrue(existing.isAmountPending());
    assertEquals(0, BigDecimal.ZERO.compareTo(existing.getAmount()));
    assertEquals(0, BigDecimal.ZERO.compareTo(existing.getOriginalAmount()));
  }

  @Test
  void updateSubscription_TurnReminderOffWithoutAmount_Throws() {
    Subscription existing = baseMonthlySub();
    existing.setAmountPending(true);
    existing.setAmount(BigDecimal.ZERO);
    existing.setOriginalAmount(BigDecimal.ZERO);
    when(subscriptionRepository.findByIdAndWalletId(existing.getId(), walletId))
        .thenReturn(Optional.of(existing));

    SubscriptionRequest request = SubscriptionRequest.builder().build();
    request.setAmountPending(false);

    assertThrows(
        IllegalArgumentException.class,
        () -> subscriptionService.updateSubscription(existing.getId(), request, walletId, userId));
  }

  @Test
  void updateSubscription_StillReminder_IgnoresIncomingAmounts() {
    Subscription existing = baseMonthlySub();
    existing.setAmountPending(true);
    existing.setAmount(BigDecimal.ZERO);
    existing.setOriginalAmount(BigDecimal.ZERO);
    when(subscriptionRepository.findByIdAndWalletId(existing.getId(), walletId))
        .thenReturn(Optional.of(existing));
    when(subscriptionRepository.save(any(Subscription.class))).thenAnswer(i -> i.getArgument(0));
    when(subscriptionMapper.mapToResponse(any()))
        .thenReturn(SubscriptionResponse.builder().build());

    SubscriptionRequest request = SubscriptionRequest.builder().build();
    request.setAmount(new BigDecimal("50.00")); // must NOT stick while still a reminder

    subscriptionService.updateSubscription(existing.getId(), request, walletId, userId);

    assertTrue(existing.isAmountPending());
    assertEquals(0, BigDecimal.ZERO.compareTo(existing.getAmount()));
  }

  @Test
  void processDueSubscriptions_ReminderSubscription_GeneratesPendingTransaction() {
    Subscription sub = baseMonthlySub();
    sub.setAmountPending(true);
    sub.setAmount(BigDecimal.ZERO);
    sub.setOriginalAmount(BigDecimal.ZERO);
    // Foreign-currency reminder: the flag must short-circuit rate resolution too.
    sub.setOriginalCurrency("USD");
    sub.setAutoExchangeRate(true);
    mockWallet.setCurrency("EUR");
    sub.setNextExecutionDate(LocalDate.of(2024, 2, 15)); // due at the fixed clock date

    when(subscriptionRepository.findAllByStatusInAndNextExecutionDateLessThanEqual(
            List.of(Subscription.Status.ACTIVE, Subscription.Status.PAUSED),
            LocalDate.of(2024, 2, 15)))
        .thenReturn(List.of(sub));

    subscriptionService.processDueSubscriptions();

    ArgumentCaptor<Transaction> txCaptor = ArgumentCaptor.forClass(Transaction.class);
    verify(transactionRepository).save(txCaptor.capture());
    Transaction generated = txCaptor.getValue();
    assertTrue(generated.isAmountPending());
    assertEquals(0, BigDecimal.ZERO.compareTo(generated.getAmount()));
    assertEquals(0, BigDecimal.ZERO.compareTo(generated.getOriginalAmount()));
    assertNull(generated.getExchangeValue());
    assertEquals("USD", generated.getOriginalCurrency());
    assertEquals(LocalDate.of(2024, 2, 15), generated.getTransactionDate());
    verify(exchangeRateService, never()).getRate(any(), any());
  }

  // ==================== Open Banking rule ====================

  private SubscriptionRequest bankRuleRequest() {
    SubscriptionRequest request = SubscriptionRequest.builder().build();
    request.setName("Netflix");
    request.setAmount(new BigDecimal("12.99"));
    request.setType("EXPENSE");
    request.setFrequencyType("MONTHLY");
    request.setFrequencyInterval(1);
    request.setStartDate(LocalDate.of(2024, 3, 15));
    request.setDuration("FOREVER");
    return request;
  }

  private Subscription existingSub() {
    Subscription existing = new Subscription();
    existing.setId(UUID.randomUUID());
    existing.setName("Netflix");
    existing.setAmount(new BigDecimal("12.99"));
    existing.setType(Subscription.Type.EXPENSE);
    existing.setFrequencyType(Subscription.Frequency.MONTHLY);
    existing.setFrequencyInterval(1);
    existing.setStartDate(LocalDate.of(2024, 1, 15));
    existing.setNextExecutionDate(LocalDate.of(2024, 2, 15));
    existing.setDuration(Subscription.Duration.FOREVER);
    existing.setStatus(Subscription.Status.ACTIVE);
    existing.setBankRule(netflixRule);
    when(subscriptionRepository.findByIdAndWalletId(existing.getId(), walletId))
        .thenReturn(Optional.of(existing));
    when(subscriptionRepository.save(any())).thenAnswer(i -> i.getArgument(0));
    lenient()
        .when(subscriptionMapper.mapToResponse(any()))
        .thenReturn(SubscriptionResponse.builder().build());
    return existing;
  }

  private final BankRule netflixRule =
      BankRule.builder().id(UUID.randomUUID()).name("Netflix").matchText("NETFLIX").build();

  @Test
  void create_withBankRuleId_linksRule() {
    SubscriptionRequest request = bankRuleRequest();
    request.setBankRuleId(netflixRule.getId());
    when(walletRepository.findById(walletId)).thenReturn(Optional.of(mockWallet));
    when(bankRuleRepository.findByIdAndWalletId(netflixRule.getId(), walletId))
        .thenReturn(Optional.of(netflixRule));
    when(subscriptionRepository.save(any(Subscription.class))).thenAnswer(i -> i.getArgument(0));
    when(subscriptionMapper.mapToResponse(any()))
        .thenReturn(SubscriptionResponse.builder().build());

    subscriptionService.createSubscription(request, walletId, userId);

    ArgumentCaptor<Subscription> captor = ArgumentCaptor.forClass(Subscription.class);
    verify(subscriptionRepository, atLeastOnce()).save(captor.capture());
    assertEquals(netflixRule, captor.getValue().getBankRule());
    assertFalse(captor.getValue().isBankDriven());
  }

  @Test
  void create_bankRuleFromOtherWallet_throws() {
    SubscriptionRequest request = bankRuleRequest();
    UUID foreign = UUID.randomUUID();
    request.setBankRuleId(foreign);
    when(walletRepository.findById(walletId)).thenReturn(Optional.of(mockWallet));
    when(bankRuleRepository.findByIdAndWalletId(foreign, walletId)).thenReturn(Optional.empty());

    IllegalArgumentException e =
        assertThrows(
            IllegalArgumentException.class,
            () -> subscriptionService.createSubscription(request, walletId, userId));
    assertEquals("Bank rule not found in this wallet", e.getMessage());
    verify(subscriptionRepository, never()).save(any());
  }

  @Test
  void create_bankDrivenWithoutRule_throws() {
    SubscriptionRequest request = bankRuleRequest();
    request.setBankDriven(true);
    when(walletRepository.findById(walletId)).thenReturn(Optional.of(mockWallet));

    IllegalArgumentException e =
        assertThrows(
            IllegalArgumentException.class,
            () -> subscriptionService.createSubscription(request, walletId, userId));
    assertEquals("Date from bank requires a bank rule", e.getMessage());
  }

  @Test
  void update_nullBankRuleId_keepsRule() {
    Subscription existing = existingSub();
    subscriptionService.updateSubscription(
        existing.getId(), SubscriptionRequest.builder().build(), walletId, userId);
    assertEquals(netflixRule, existing.getBankRule());
  }

  @Test
  void update_clearBankRule_removesRuleAndBankDriven() {
    Subscription existing = existingSub();
    existing.setBankDriven(true);
    existing.setNextExecutionDate(LocalDate.of(2023, 1, 15)); // stale while bank-driven
    SubscriptionRequest request = SubscriptionRequest.builder().build();
    request.setClearBankRule(true);
    request.setBankDriven(true); // clear wins

    subscriptionService.updateSubscription(existing.getId(), request, walletId, userId);

    assertNull(existing.getBankRule());
    assertFalse(existing.isBankDriven());
    assertTrue(existing.getNextExecutionDate().isAfter(LocalDate.of(2024, 2, 14)));
  }

  @Test
  void update_bankDrivenOff_recalculatesNextDate() {
    Subscription existing = existingSub();
    existing.setBankDriven(true);
    existing.setNextExecutionDate(LocalDate.of(2023, 1, 15)); // stale while bank-driven
    SubscriptionRequest request = SubscriptionRequest.builder().build();
    request.setBankDriven(false);

    subscriptionService.updateSubscription(existing.getId(), request, walletId, userId);

    assertFalse(existing.isBankDriven());
    assertTrue(existing.getNextExecutionDate().isAfter(LocalDate.of(2024, 2, 14)));
  }

  // ==================== Bank-driven execution ====================

  private Subscription bankDrivenSub() {
    Subscription sub = new Subscription();
    sub.setId(UUID.randomUUID());
    sub.setWallet(mockWallet);
    sub.setName("Netflix");
    sub.setAmount(new BigDecimal("12.99"));
    sub.setOriginalAmount(new BigDecimal("12.99"));
    sub.setType(Subscription.Type.EXPENSE);
    sub.setFrequencyType(Subscription.Frequency.MONTHLY);
    sub.setFrequencyInterval(1);
    sub.setStartDate(LocalDate.of(2024, 1, 1));
    sub.setNextExecutionDate(LocalDate.of(2024, 1, 1));
    sub.setDuration(Subscription.Duration.FOREVER);
    sub.setStatus(Subscription.Status.ACTIVE);
    sub.setBankRule(netflixRule);
    sub.setBankDriven(true);
    lenient().when(subscriptionRepository.save(any())).thenAnswer(i -> i.getArgument(0));
    lenient().when(transactionRepository.save(any())).thenAnswer(i -> i.getArgument(0));
    return sub;
  }

  private static SubscriptionService.BankFill fill() {
    return new SubscriptionService.BankFill(
        LocalDate.of(2024, 2, 6), new BigDecimal("13.50"), new BigDecimal("13.50"), "EUR", null);
  }

  @Test
  void executeFromBank_usesSubAmount_whenValued() {
    Subscription sub = bankDrivenSub();
    Transaction tx = subscriptionService.executeFromBank(sub, fill(), false);

    assertEquals(0, new BigDecimal("12.99").compareTo(tx.getAmount()));
    assertEquals(LocalDate.of(2024, 2, 6), tx.getTransactionDate());
    assertEquals("Recurring: Netflix (#1); From OpenBanking", tx.getNotes());
    assertSame(sub, tx.getSubscription());
    assertTrue(tx.isImported());
    assertFalse(tx.isNeedsReview());
    assertEquals(1, sub.getExecutedTimes());
    assertEquals(LocalDate.of(2024, 2, 6), sub.getLastExecutionDate());
    verify(eventPublisher, never()).publishEvent(any());
  }

  @Test
  void executeFromBank_usesBankAmount_whenPending() {
    Subscription sub = bankDrivenSub();
    sub.setAmountPending(true);
    sub.setAmount(BigDecimal.ZERO);
    sub.setOriginalAmount(BigDecimal.ZERO);

    Transaction tx = subscriptionService.executeFromBank(sub, fill(), true);

    assertEquals(0, new BigDecimal("13.50").compareTo(tx.getAmount()));
    assertEquals(0, new BigDecimal("13.50").compareTo(tx.getOriginalAmount()));
    assertEquals("EUR", tx.getOriginalCurrency());
    assertFalse(tx.isAmountPending());
    ArgumentCaptor<Object> event = ArgumentCaptor.forClass(Object.class);
    verify(eventPublisher).publishEvent(event.capture());
    WalletActivityEvent e = (WalletActivityEvent) event.getValue();
    assertEquals(Notification.NotificationType.RECURRING_EXECUTED, e.type());
    assertEquals(0, new BigDecimal("13.50").compareTo(e.amount()));
  }

  @Test
  void executeFromBank_timesNotes_andCompletes() {
    Subscription sub = bankDrivenSub();
    sub.setDuration(Subscription.Duration.TIMES);
    sub.setDurationTimes(1);

    Transaction tx = subscriptionService.executeFromBank(sub, fill(), false);

    assertEquals("Recurring: Netflix (1 / 1); From OpenBanking", tx.getNotes());
    assertEquals(Subscription.Status.COMPLETED, sub.getStatus());
  }

  @Test
  void executeFromBank_doesNotMoveNextExecutionDate() {
    Subscription sub = bankDrivenSub();
    subscriptionService.executeFromBank(sub, fill(), false);
    assertEquals(LocalDate.of(2024, 1, 1), sub.getNextExecutionDate());
  }

  @Test
  void cron_skipsBankDriven() {
    Subscription sub = bankDrivenSub();
    when(subscriptionRepository.findAllByStatusInAndNextExecutionDateLessThanEqual(any(), any()))
        .thenReturn(List.of(sub));

    subscriptionService.processDueSubscriptions();

    verify(transactionRepository, never()).save(any());
    assertEquals(0, sub.getExecutedTimes());
  }

  @Test
  void create_bankDrivenPastStart_noCatchUp() {
    SubscriptionRequest request = bankRuleRequest();
    request.setStartDate(LocalDate.of(2024, 1, 1)); // in the past → would catch up
    request.setBankRuleId(netflixRule.getId());
    request.setBankDriven(true);
    when(bankRuleRepository.findByIdAndWalletId(netflixRule.getId(), walletId))
        .thenReturn(Optional.of(netflixRule));
    when(walletRepository.findById(walletId)).thenReturn(Optional.of(mockWallet));
    when(subscriptionRepository.save(any(Subscription.class))).thenAnswer(i -> i.getArgument(0));
    when(subscriptionMapper.mapToResponse(any()))
        .thenReturn(SubscriptionResponse.builder().build());

    subscriptionService.createSubscription(request, walletId, userId);

    verify(transactionRepository, never()).save(any());
  }

  @Test
  void runScheduledOccurrence_returnsGeneratedTransaction() {
    Subscription sub = bankDrivenSub();
    sub.setBankDriven(false);
    sub.setNextExecutionDate(LocalDate.of(2024, 2, 8));

    Transaction tx = subscriptionService.runScheduledOccurrence(sub, false);

    assertEquals(LocalDate.of(2024, 2, 8), tx.getTransactionDate());
    assertEquals(LocalDate.of(2024, 3, 8), sub.getNextExecutionDate());
  }

  @Test
  void runScheduledOccurrence_earlyRunAdvancesSchedule() {
    // Bank sync runs a future occurrence early (today is 2024-02-15): a second run must not repeat
    // the same date.
    Subscription sub = bankDrivenSub();
    sub.setBankDriven(false);
    sub.setNextExecutionDate(LocalDate.of(2024, 2, 17));

    Transaction first = subscriptionService.runScheduledOccurrence(sub, false);
    Transaction second = subscriptionService.runScheduledOccurrence(sub, false);

    assertEquals(LocalDate.of(2024, 2, 17), first.getTransactionDate());
    assertEquals(LocalDate.of(2024, 3, 17), second.getTransactionDate());
    assertEquals(LocalDate.of(2024, 4, 17), sub.getNextExecutionDate());
  }
}
