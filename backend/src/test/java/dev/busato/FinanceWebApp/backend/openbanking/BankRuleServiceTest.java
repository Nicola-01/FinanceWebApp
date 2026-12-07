package dev.busato.FinanceWebApp.backend.openbanking;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import dev.busato.FinanceWebApp.backend.exceptions.OpenBankingDisabledException;
import dev.busato.FinanceWebApp.backend.exceptions.TagNotFoundException;
import dev.busato.FinanceWebApp.backend.mappers.TagMapper;
import dev.busato.FinanceWebApp.backend.model.BankRule;
import dev.busato.FinanceWebApp.backend.model.BankRuleDirection;
import dev.busato.FinanceWebApp.backend.model.Subscription;
import dev.busato.FinanceWebApp.backend.model.Tag;
import dev.busato.FinanceWebApp.backend.model.Transaction;
import dev.busato.FinanceWebApp.backend.model.Wallet;
import dev.busato.FinanceWebApp.backend.openbanking.BankDtos.BankRuleRequest;
import dev.busato.FinanceWebApp.backend.openbanking.BankDtos.BankRuleResponse;
import dev.busato.FinanceWebApp.backend.repository.BankRuleRepository;
import dev.busato.FinanceWebApp.backend.repository.SubscriptionRepository;
import dev.busato.FinanceWebApp.backend.repository.TagRepository;
import dev.busato.FinanceWebApp.backend.repository.TransactionRepository;
import dev.busato.FinanceWebApp.backend.repository.WalletRepository;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class BankRuleServiceTest {

  @Mock BankRuleRepository ruleRepository;
  @Mock SubscriptionRepository subscriptionRepository;
  @Mock TagRepository tagRepository;
  @Mock WalletRepository walletRepository;
  @Mock BankLinkService bankLinkService;
  @Mock TagMapper tagMapper;
  @Mock TransactionRepository transactionRepository;
  @InjectMocks BankRuleService service;

  final UUID userId = UUID.randomUUID();
  final UUID walletId = UUID.randomUUID();
  Wallet wallet;

  @BeforeEach
  void setUp() {
    wallet = new Wallet();
    wallet.setId(walletId);
    lenient().when(walletRepository.findById(walletId)).thenReturn(Optional.of(wallet));
    lenient()
        .when(ruleRepository.save(any(BankRule.class)))
        .thenAnswer(
            i -> {
              BankRule r = i.getArgument(0);
              if (r.getId() == null) r.setId(UUID.randomUUID());
              return r;
            });
    lenient()
        .when(ruleRepository.findByWalletIdAndNameIgnoreCase(any(), any()))
        .thenReturn(Optional.empty());
  }

  private static BankRuleRequest req(String name, String text) {
    return new BankRuleRequest(name, text, false, null, null, null, null, null, null, null);
  }

  private BankRule existing(String name) {
    return BankRule.builder()
        .id(UUID.randomUUID())
        .wallet(wallet)
        .name(name)
        .matchText("X")
        .build();
  }

  private static Subscription sub(String name) {
    return Subscription.builder().name(name).build();
  }

  @Test
  void create_valid_trimsAndSaves() {
    BankRuleResponse r = service.create(userId, walletId, req("  Amazon ", " AMZN "));
    assertEquals("Amazon", r.name());
    assertEquals("AMZN", r.matchText());
    assertTrue(r.ignoreCase());
    assertEquals(List.of(), r.usedBy());
  }

  @Test
  void create_duplicateNameDifferentCase_throws() {
    when(ruleRepository.findByWalletIdAndNameIgnoreCase(walletId, "Amazon"))
        .thenReturn(Optional.of(existing("amazon")));
    assertThrows(
        IllegalArgumentException.class, () -> service.create(userId, walletId, req("Amazon", "A")));
    verify(ruleRepository, never()).save(any());
  }

  @Test
  void update_sameNameSameRule_ok() {
    BankRule rule = existing("Amazon");
    when(ruleRepository.findByIdAndWalletId(rule.getId(), walletId)).thenReturn(Optional.of(rule));
    when(ruleRepository.findByWalletIdAndNameIgnoreCase(walletId, "Amazon"))
        .thenReturn(Optional.of(rule));
    BankRuleResponse r = service.update(userId, walletId, rule.getId(), req("Amazon", "AMZN"));
    assertEquals("AMZN", r.matchText());
  }

  @Test
  void update_renameToOtherRulesName_throws() {
    BankRule rule = existing("Amazon");
    when(ruleRepository.findByIdAndWalletId(rule.getId(), walletId)).thenReturn(Optional.of(rule));
    when(ruleRepository.findByWalletIdAndNameIgnoreCase(walletId, "Fuel"))
        .thenReturn(Optional.of(existing("fuel")));
    assertThrows(
        IllegalArgumentException.class,
        () -> service.update(userId, walletId, rule.getId(), req("Fuel", "AMZN")));
  }

  @Test
  void update_otherWalletRule_throws() {
    UUID ruleId = UUID.randomUUID();
    when(ruleRepository.findByIdAndWalletId(ruleId, walletId)).thenReturn(Optional.empty());
    IllegalArgumentException e =
        assertThrows(
            IllegalArgumentException.class,
            () -> service.update(userId, walletId, ruleId, req("A", "B")));
    assertEquals("Bank rule not found", e.getMessage());
  }

  @Test
  void create_placeholderTag_throwsTagNotFound() {
    Tag placeholder = new Tag();
    placeholder.setPlaceholder(true);
    when(tagRepository.findByNameIgnoreCaseAndWalletId("To categorise", walletId))
        .thenReturn(Optional.of(placeholder));
    assertThrows(
        TagNotFoundException.class,
        () ->
            service.create(
                userId,
                walletId,
                new BankRuleRequest(
                    "A", "B", false, null, "To categorise", null, null, null, null, null)));
  }

  @Test
  void create_unknownTag_throwsTagNotFound() {
    when(tagRepository.findByNameIgnoreCaseAndWalletId("Nope", walletId))
        .thenReturn(Optional.empty());
    assertThrows(
        TagNotFoundException.class,
        () ->
            service.create(
                userId,
                walletId,
                new BankRuleRequest("A", "B", false, null, "Nope", null, null, null, null, null)));
  }

  @Test
  void create_withTag_linksIt() {
    Tag food = new Tag();
    food.setName("Food");
    when(tagRepository.findByNameIgnoreCaseAndWalletId("Food", walletId))
        .thenReturn(Optional.of(food));
    service.create(
        userId,
        walletId,
        new BankRuleRequest("A", "B", false, false, "Food", "Shop", null, null, null, null));
    verify(ruleRepository)
        .save(
            argThat(
                r -> r.getTag() == food && "Shop".equals(r.getRenameTo()) && !r.isIgnoreCase()));
  }

  @Test
  void create_direction_isSavedAndReturned() {
    BankRuleResponse r =
        service.create(
            userId,
            walletId,
            new BankRuleRequest(
                "A", "B", false, null, null, null, null, null, null, BankRuleDirection.INCOME));
    assertEquals(BankRuleDirection.INCOME, r.direction());
    verify(ruleRepository).save(argThat(rule -> rule.getDirection() == BankRuleDirection.INCOME));
  }

  @Test
  void create_nullDirection_defaultsToBoth() {
    BankRuleResponse r = service.create(userId, walletId, req("A", "B"));
    assertEquals(BankRuleDirection.BOTH, r.direction());
  }

  @Test
  void applyToReview_incomeRuleSkipsExpenseImport() {
    BankRule r = rule("Ricarica", "ricarica");
    r.setDirection(BankRuleDirection.INCOME);
    r.setRenameTo("Top-up");
    Transaction tx = toReview("RICARICA REVOLUT", "ref 1", LocalDate.of(2026, 11, 6));
    tx.setType(Transaction.Type.EXPENSE);
    when(ruleRepository.findAllByWalletIdOrderByNameAsc(walletId)).thenReturn(List.of(r));
    when(transactionRepository.findAllByWalletIdAndImportedTrueAndTagPlaceholderTrue(walletId))
        .thenReturn(List.of(tx));

    var res = service.applyToReview(userId, walletId);

    assertEquals(0, res.updated());
    assertEquals("RICARICA REVOLUT", tx.getName());
  }

  @Test
  void create_featureDisabled_throwsOpenBankingDisabled() {
    doThrow(new OpenBankingDisabledException()).when(bankLinkService).requireFeature(userId);
    assertThrows(
        OpenBankingDisabledException.class, () -> service.create(userId, walletId, req("A", "B")));
    verify(ruleRepository, never()).save(any());
  }

  @Test
  void create_invalidRegex_throws() {
    assertThrows(
        IllegalArgumentException.class,
        () ->
            service.create(
                userId,
                walletId,
                new BankRuleRequest("A", "(", true, null, null, null, null, null, null, null)));
  }

  @Test
  void list_includesUsedBy() {
    BankRule a = existing("A");
    when(ruleRepository.findAllByWalletIdOrderByNameAsc(walletId)).thenReturn(List.of(a));
    when(subscriptionRepository.findAllByBankRuleId(a.getId()))
        .thenReturn(List.of(sub("Netflix"), sub("Spotify")));
    assertEquals(List.of("Netflix", "Spotify"), service.list(userId, walletId).get(0).usedBy());
  }

  @Test
  void list_countsTransactionsPerRule_zeroWhenNone() {
    BankRule a = existing("A");
    BankRule b = existing("B");
    when(ruleRepository.findAllByWalletIdOrderByNameAsc(walletId)).thenReturn(List.of(a, b));
    when(transactionRepository.countByBankRule(walletId))
        .thenReturn(List.<Object[]>of(new Object[] {a.getId(), 3L}));

    List<BankRuleResponse> res = service.list(userId, walletId);

    assertEquals(3L, res.get(0).transactionCount());
    assertEquals(0L, res.get(1).transactionCount());
    verify(transactionRepository, never()).countByBankRuleId(any());
  }

  @Test
  void delete_inUse_throwsUsedBy() {
    BankRule a = existing("A");
    when(ruleRepository.findByIdAndWalletId(a.getId(), walletId)).thenReturn(Optional.of(a));
    when(subscriptionRepository.findAllByBankRuleId(a.getId()))
        .thenReturn(List.of(sub("Netflix"), sub("Spotify")));
    IllegalArgumentException e =
        assertThrows(
            IllegalArgumentException.class, () -> service.delete(userId, walletId, a.getId()));
    assertEquals("Used by: Netflix, Spotify", e.getMessage());
    verify(ruleRepository, never()).delete(any());
  }

  @Test
  void delete_unused_deletes() {
    BankRule a = existing("A");
    when(ruleRepository.findByIdAndWalletId(a.getId(), walletId)).thenReturn(Optional.of(a));
    when(subscriptionRepository.findAllByBankRuleId(a.getId())).thenReturn(List.of());
    service.delete(userId, walletId, a.getId());
    verify(ruleRepository).delete(a);
  }

  // --- apply to "To categorise" ---

  private Transaction toReview(String name, String notes, LocalDate date) {
    Tag review = Tag.builder().name("To review").placeholder(true).build();
    return Transaction.builder()
        .name(name)
        .notes(notes)
        .tag(review)
        .imported(true)
        .needsReview(true)
        .transactionDate(date)
        .build();
  }

  private BankRule rule(String name, String text) {
    return BankRule.builder()
        .id(UUID.randomUUID())
        .wallet(wallet)
        .name(name)
        .matchText(text)
        .build();
  }

  @Test
  void applyToReview_tagsRenamesAndFixesDate() {
    Tag food = Tag.builder().name("Food").build();
    BankRule r = rule("Conad", "conad");
    r.setTag(food);
    r.setRenameTo("Conad");
    r.setDateFromName(true);
    Transaction tx = toReview("CONAD 03.11.2026", "ref 1", LocalDate.of(2026, 11, 6));
    when(ruleRepository.findAllByWalletIdOrderByNameAsc(walletId)).thenReturn(List.of(r));
    when(transactionRepository.findAllByWalletIdAndImportedTrueAndTagPlaceholderTrue(walletId))
        .thenReturn(List.of(tx));

    var res = service.applyToReview(userId, walletId);

    assertEquals(1, res.updated());
    assertEquals(0, res.collisions());
    assertEquals(food, tx.getTag());
    assertEquals(false, tx.isNeedsReview());
    assertEquals("Conad", tx.getName());
    assertEquals("Bank: CONAD 03.11.2026; ref 1", tx.getNotes());
    assertEquals(LocalDate.of(2026, 11, 3), tx.getTransactionDate());
    verify(transactionRepository).saveAll(List.of(tx));
  }

  @Test
  void applyToReview_recordsBankRuleId() {
    BankRule r = rule("Conad", "conad");
    r.setRenameTo("Conad");
    Transaction tx = toReview("CONAD 03.11.2026", "ref 1", LocalDate.of(2026, 11, 6));
    when(ruleRepository.findAllByWalletIdOrderByNameAsc(walletId)).thenReturn(List.of(r));
    when(transactionRepository.findAllByWalletIdAndImportedTrueAndTagPlaceholderTrue(walletId))
        .thenReturn(List.of(tx));

    service.applyToReview(userId, walletId);

    assertEquals(r.getId(), tx.getBankRuleId());
  }

  @Test
  void applyToReview_clearNameWinsOverRename() {
    BankRule r = rule("Conad", "conad");
    r.setRenameTo("Conad");
    r.setClearName(true);
    Transaction tx = toReview("CONAD 03.11.2026", "ref 1", LocalDate.of(2026, 11, 6));
    when(ruleRepository.findAllByWalletIdOrderByNameAsc(walletId)).thenReturn(List.of(r));
    when(transactionRepository.findAllByWalletIdAndImportedTrueAndTagPlaceholderTrue(walletId))
        .thenReturn(List.of(tx));

    var res = service.applyToReview(userId, walletId);

    assertEquals(1, res.updated());
    assertEquals("", tx.getName());
    assertEquals("Bank: CONAD 03.11.2026; ref 1", tx.getNotes());
  }

  @Test
  void applyToReview_matchesOriginalBankNameOfRenamedImport() {
    Tag food = Tag.builder().name("Food").build();
    BankRule r = rule("Conad", "conad");
    r.setTag(food);
    r.setRenameTo("Conad");
    r.setReviewFirst(true);
    // Renamed at import by a tag-less version of the rule: still to categorise.
    Transaction tx = toReview("Conad", "Bank: CONAD SPA", LocalDate.of(2026, 11, 6));
    when(ruleRepository.findAllByWalletIdOrderByNameAsc(walletId)).thenReturn(List.of(r));
    when(transactionRepository.findAllByWalletIdAndImportedTrueAndTagPlaceholderTrue(walletId))
        .thenReturn(List.of(tx));

    var res = service.applyToReview(userId, walletId);

    assertEquals(1, res.updated());
    assertEquals(food, tx.getTag());
    assertTrue(tx.isNeedsReview()); // review first
    assertEquals("Bank: CONAD SPA", tx.getNotes()); // not duplicated
  }

  @Test
  void applyToReview_collisionAndNoActionLeaveUntouched() {
    BankRule a = rule("A", "shop");
    a.setRenameTo("A");
    BankRule b = rule("B", "shop");
    b.setRenameTo("B");
    BankRule subOnly = rule("Rent", "rent");
    Transaction clash = toReview("SHOP 1", null, LocalDate.of(2026, 11, 6));
    Transaction rent = toReview("RENT NOV", null, LocalDate.of(2026, 11, 6));
    when(ruleRepository.findAllByWalletIdOrderByNameAsc(walletId))
        .thenReturn(List.of(a, b, subOnly));
    when(transactionRepository.findAllByWalletIdAndImportedTrueAndTagPlaceholderTrue(walletId))
        .thenReturn(List.of(clash, rent));

    var res = service.applyToReview(userId, walletId);

    assertEquals(0, res.updated());
    assertEquals(1, res.collisions());
    assertEquals("SHOP 1", clash.getName());
    assertEquals("RENT NOV", rent.getName());
    verify(transactionRepository).saveAll(List.of());
  }

  @Test
  void applyToReview_featureDisabled_throws() {
    doThrow(new OpenBankingDisabledException()).when(bankLinkService).requireFeature(userId);
    assertThrows(OpenBankingDisabledException.class, () -> service.applyToReview(userId, walletId));
  }
}
