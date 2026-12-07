package dev.busato.FinanceWebApp.backend.repository;

import dev.busato.FinanceWebApp.backend.model.WalletAccess;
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
public interface WalletAccessRepository
    extends JpaRepository<WalletAccess, WalletAccess.WalletAccessId> {
  @EntityGraph(attributePaths = {"wallet"})
  List<WalletAccess> findAllByUserId(UUID uuid);

  List<WalletAccess> findAllByWalletId(UUID walletId);

  Optional<WalletAccess> findByUserIdAndWalletId(UUID userID, UUID walletID);

  // wallet fetched eagerly: the report jobs read it outside any session (scheduler thread)
  @EntityGraph(attributePaths = {"wallet"})
  List<WalletAccess> findAllByUserIdAndStatus(
      UUID userId, WalletAccess.InvitationStatus invitationStatus);

  /**
   * Recipient source for the notification dispatcher: all members of a wallet in a given status.
   */
  @EntityGraph(attributePaths = {"user", "wallet"})
  List<WalletAccess> findAllByWalletIdAndStatus(
      UUID walletId, WalletAccess.InvitationStatus status);

  Optional<WalletAccess> findByWalletIdAndUserIdAndRole(
      UUID walletId, UUID userId, WalletAccess.WalletRole role);

  Optional<WalletAccess> findByWalletIdAndUserId(UUID walletId, UUID userId);

  // demo wallets are excluded from admin activity stats
  @Query(
      """
      SELECT COUNT(wa) FROM WalletAccess wa
      WHERE wa.user.id = :userId AND wa.role = :role AND wa.status = :status
        AND wa.wallet.name NOT IN ('Demo Wallet', 'Portafoglio Demo')
      """)
  long countByUserIdAndRoleAndStatus(
      @Param("userId") UUID userId,
      @Param("role") WalletAccess.WalletRole role,
      @Param("status") WalletAccess.InvitationStatus status);

  boolean existsByWalletIdAndUserId(UUID walletId, UUID userId);

  boolean existsByWalletIdAndUserIdAndStatusIn(
      UUID walletId, UUID userId, WalletAccess.InvitationStatus[] statuses);

  boolean existsByWalletIdAndUserIdAndStatusInAndUpdatedAtAfter(
      UUID walletId,
      UUID userId,
      Collection<WalletAccess.InvitationStatus> statuses,
      LocalDate date);

  Optional<WalletAccess> findByWalletIdAndRole(UUID walletId, WalletAccess.WalletRole role);

  /** Removes every access row belonging to a user (used when the account itself is deleted). */
  void deleteAllByUserId(UUID userId);
}
