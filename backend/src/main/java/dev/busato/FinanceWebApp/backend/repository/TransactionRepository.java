package dev.busato.FinanceWebApp.backend.repository;

import dev.busato.FinanceWebApp.backend.model.Tag;
import dev.busato.FinanceWebApp.backend.model.Transaction;
import dev.busato.FinanceWebApp.backend.model.WalletAccess;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

@Repository
public interface TransactionRepository extends JpaRepository<Transaction, UUID> {
  // subscription fetched eagerly: the report jobs read its name outside any session (scheduler).
  // LOAD (not FETCH) so the other associations (e.g. tag) keep their own fetch type.
  @EntityGraph(
      attributePaths = {"subscription"},
      type = EntityGraph.EntityGraphType.LOAD)
  List<Transaction> getAllByWalletId(UUID walletID);

  boolean existsByTag(Tag tag);

  /** Bank imports still "To categorise" (on the wallet's placeholder tag). */
  List<Transaction> findAllByWalletIdAndImportedTrueAndTagPlaceholderTrue(UUID walletId);

  Optional<Transaction> findByIdAndWalletId(UUID id, UUID walletId);

  /** Manual (or subscription-generated) rows a bank import may merge into. */
  List<Transaction> findAllByWalletIdAndTransactionDateAndTypeAndImportedFalse(
      UUID walletId, LocalDate transactionDate, Transaction.Type type);

  List<Transaction> findAllBySubscriptionIdAndTransactionDateBetween(
      UUID subscriptionId, LocalDate from, LocalDate to);

  /** Columns the admin activity stats need; no amount is ever selected. */
  interface ActivityRow {
    UUID getId();

    LocalDate getTransactionDate();

    boolean isImported();

    UUID getSubscriptionId();
  }

  /** Activity rows of every transaction in the wallets where the user holds the given access. */
  @Query(
      """
      SELECT t.id AS id, t.transactionDate AS transactionDate, t.imported AS imported,
             t.subscription.id AS subscriptionId
      FROM Transaction t
      WHERE t.wallet.id IN (
        SELECT wa.wallet.id FROM WalletAccess wa
        WHERE wa.user.id = :userId AND wa.role = :role AND wa.status = :status
          AND wa.wallet.name NOT IN ('Demo Wallet', 'Portafoglio Demo'))
      """)
  List<ActivityRow> findActivityRowsInWalletsOwnedBy(
      @Param("userId") UUID userId,
      @Param("role") WalletAccess.WalletRole role,
      @Param("status") WalletAccess.InvitationStatus status);

  boolean existsByIdAndWalletId(UUID id, UUID walletId);

  long countByWalletId(UUID walletId);

  long countByBankRuleId(UUID bankRuleId);

  /** Per-rule transaction counts for one wallet; rules with no rows are absent from the result. */
  @Query(
      """
      SELECT t.bankRuleId AS ruleId, COUNT(t) AS total
      FROM Transaction t
      WHERE t.wallet.id = :walletId
        AND t.bankRuleId IS NOT NULL
      GROUP BY t.bankRuleId
      """)
  List<Object[]> countByBankRule(@Param("walletId") UUID walletId);

  @Query(
      """
      SELECT COALESCE(SUM(t.amount), 0)
      FROM Transaction t
      WHERE t.wallet.id = :walletId
        AND t.type = :type
        AND t.transactionDate BETWEEN :from AND :to
      """)
  BigDecimal sumAmountByWalletAndDateRange(
      @Param("walletId") UUID walletId,
      @Param("type") Transaction.Type type,
      @Param("from") LocalDate from,
      @Param("to") LocalDate to);

  @Query(
      """
      SELECT COALESCE(SUM(t.amount), 0)
      FROM Transaction t
      WHERE t.wallet.id = :walletId
        AND t.type = :type
        AND t.transactionDate BETWEEN :from AND :to
        AND t.tag.id IN :tagIds
      """)
  BigDecimal sumAmountByWalletAndDateRangeAndTags(
      @Param("walletId") UUID walletId,
      @Param("type") Transaction.Type type,
      @Param("from") LocalDate from,
      @Param("to") LocalDate to,
      @Param("tagIds") Collection<UUID> tagIds);
}
