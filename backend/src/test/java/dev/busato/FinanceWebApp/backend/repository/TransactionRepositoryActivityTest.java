package dev.busato.FinanceWebApp.backend.repository;

import static org.junit.jupiter.api.Assertions.*;

import dev.busato.FinanceWebApp.backend.model.Transaction;
import dev.busato.FinanceWebApp.backend.model.User;
import dev.busato.FinanceWebApp.backend.model.Wallet;
import dev.busato.FinanceWebApp.backend.model.WalletAccess;
import java.math.BigDecimal;
import java.time.LocalDate;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.boot.test.autoconfigure.orm.jpa.TestEntityManager;
import org.springframework.test.context.ActiveProfiles;

@DataJpaTest
@ActiveProfiles("test")
class TransactionRepositoryActivityTest {

  @Autowired private TestEntityManager entityManager;
  @Autowired private TransactionRepository transactionRepository;

  @Test
  void findActivityRowsInWalletsOwnedBy_ShouldExcludeDemoWallets() {
    User user = new User();
    user.setUsername("activity@example.com");
    user.setEmail("activity@example.com");
    user.setPassword("password");
    user.setRole(User.Role.USER);
    user.setTokenVersion(1);
    user = entityManager.persistAndFlush(user);

    Wallet normal = ownedWallet(user, "Real Wallet");
    Wallet demo = ownedWallet(user, "Demo Wallet");
    addTransaction(normal);
    addTransaction(demo);
    entityManager.clear();

    var rows =
        transactionRepository.findActivityRowsInWalletsOwnedBy(
            user.getId(), WalletAccess.WalletRole.OWNER, WalletAccess.InvitationStatus.ACCEPTED);

    assertEquals(1, rows.size());
  }

  private Wallet ownedWallet(User user, String name) {
    Wallet wallet = new Wallet();
    wallet.setName(name);
    wallet.setCurrency("EUR");
    wallet = entityManager.persistAndFlush(wallet);

    WalletAccess access = new WalletAccess();
    access.setId(new WalletAccess.WalletAccessId(user.getId(), wallet.getId()));
    access.setUser(user);
    access.setWallet(wallet);
    access.setRole(WalletAccess.WalletRole.OWNER);
    access.setStatus(WalletAccess.InvitationStatus.ACCEPTED);
    entityManager.persistAndFlush(access);
    return wallet;
  }

  private void addTransaction(Wallet wallet) {
    Transaction tx = new Transaction();
    tx.setWallet(wallet);
    tx.setName("Test");
    tx.setAmount(new BigDecimal("1.00"));
    tx.setOriginalAmount(new BigDecimal("1.00"));
    tx.setType(Transaction.Type.EXPENSE);
    tx.setTransactionDate(LocalDate.now());
    entityManager.persistAndFlush(tx);
  }
}
