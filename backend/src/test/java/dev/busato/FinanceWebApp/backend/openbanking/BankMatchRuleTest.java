package dev.busato.FinanceWebApp.backend.openbanking;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.busato.FinanceWebApp.backend.model.BankRule;
import dev.busato.FinanceWebApp.backend.model.BankRuleDirection;
import dev.busato.FinanceWebApp.backend.model.Transaction;
import java.time.Duration;
import org.junit.jupiter.api.Test;

class BankMatchRuleTest {

  private static BankRule rule(String text, boolean regex, boolean ignoreCase) {
    return BankRule.builder().name("R").matchText(text).regex(regex).ignoreCase(ignoreCase).build();
  }

  @Test
  void matches_plainContains_ignoreCase() {
    assertTrue(
        BankMatchRule.matches(
            rule("netflix", false, true), "NETFLIX.COM 123", Transaction.Type.EXPENSE));
  }

  @Test
  void matches_plain_caseSensitive() {
    assertFalse(
        BankMatchRule.matches(
            rule("netflix", false, false), "NETFLIX.COM 123", Transaction.Type.EXPENSE));
    assertTrue(
        BankMatchRule.matches(
            rule("NETFLIX", false, false), "NETFLIX.COM 123", Transaction.Type.EXPENSE));
  }

  @Test
  void matches_regex_find() {
    assertTrue(
        BankMatchRule.matches(
            rule("^SPOTIFY\\s+P\\d+", true, true), "SPOTIFY P3A9", Transaction.Type.EXPENSE));
  }

  @Test
  void matches_regex_caseSensitive_false() {
    assertFalse(
        BankMatchRule.matches(
            rule("^spotify", true, false), "SPOTIFY P3A9", Transaction.Type.EXPENSE));
  }

  @Test
  void matches_dotStar_matchesAnyName() {
    assertTrue(BankMatchRule.matches(rule(".*", true, true), "anything", Transaction.Type.EXPENSE));
  }

  @Test
  void matches_nullName_false() {
    assertFalse(BankMatchRule.matches(rule("x", false, true), null, Transaction.Type.EXPENSE));
    assertFalse(BankMatchRule.matches(rule(".*", true, true), null, Transaction.Type.EXPENSE));
  }

  @Test
  void matches_blankText_false() {
    assertFalse(
        BankMatchRule.matches(rule("  ", false, true), "NETFLIX", Transaction.Type.EXPENSE));
    assertFalse(
        BankMatchRule.matches(rule(null, false, true), "NETFLIX", Transaction.Type.EXPENSE));
  }

  @Test
  void matches_invalidRegex_false() {
    assertFalse(BankMatchRule.matches(rule("([", true, true), "NETFLIX", Transaction.Type.EXPENSE));
  }

  @Test
  void validate_invalidRegex_throws() {
    IllegalArgumentException e =
        assertThrows(
            IllegalArgumentException.class, () -> BankMatchRule.validate(rule("([", true, true)));
    assertTrue(e.getMessage().startsWith("Invalid bank match regex"));
  }

  @Test
  void validate_blankText_throws() {
    IllegalArgumentException e =
        assertThrows(
            IllegalArgumentException.class, () -> BankMatchRule.validate(rule("  ", false, true)));
    assertEquals("Bank match text is required", e.getMessage());
  }

  @Test
  void validate_blankRenameTo_becomesNull() {
    BankRule r = rule("AMZN", false, true);
    r.setRenameTo("   ");
    BankMatchRule.validate(r);
    assertNull(r.getRenameTo());
  }

  @Test
  void validate_trimsNameTextAndRenameTo() {
    BankRule r = rule("  AMZN ", false, true);
    r.setName(" Amazon ");
    r.setRenameTo(" Amazon ");
    BankMatchRule.validate(r);
    assertEquals("Amazon", r.getName());
    assertEquals("AMZN", r.getMatchText());
    assertEquals("Amazon", r.getRenameTo());
  }

  @Test
  void validate_nameTooLong_throws() {
    BankRule r = rule("AMZN", false, true);
    r.setName("x".repeat(51));
    assertThrows(IllegalArgumentException.class, () -> BankMatchRule.validate(r));
  }

  @Test
  void validate_blankName_throws() {
    BankRule r = rule("AMZN", false, true);
    r.setName(" ");
    assertThrows(IllegalArgumentException.class, () -> BankMatchRule.validate(r));
  }

  @Test
  void validate_renameToTooLong_throws() {
    BankRule r = rule("AMZN", false, true);
    r.setRenameTo("x".repeat(101));
    assertThrows(IllegalArgumentException.class, () -> BankMatchRule.validate(r));
  }

  @Test
  void validate_validRule_ok() {
    BankRule r = rule("NETFLIX", true, true);
    BankMatchRule.validate(r);
    assertEquals("NETFLIX", r.getMatchText());
  }

  @Test
  void matches_catastrophicRegex_givesUpAsNoMatch() {
    String name = "a".repeat(40) + "!";
    assertTimeoutPreemptively(
        Duration.ofSeconds(2),
        () ->
            assertFalse(
                BankMatchRule.matches(
                    rule("(.*a){12}$", true, true), name, Transaction.Type.EXPENSE)));
  }

  @Test
  void validate_tooLongText_throws() {
    IllegalArgumentException e =
        assertThrows(
            IllegalArgumentException.class,
            () -> BankMatchRule.validate(rule("x".repeat(201), false, true)));
    assertEquals("Bank match text must be at most 200 characters", e.getMessage());
  }

  @Test
  void matches_incomeRule_skipsExpenseRow() {
    BankRule r = rule("Ricarica", false, true);
    r.setDirection(BankRuleDirection.INCOME);
    assertFalse(BankMatchRule.matches(r, "Ricarica Revolut", Transaction.Type.EXPENSE));
    assertTrue(BankMatchRule.matches(r, "Ricarica Revolut", Transaction.Type.INCOME));
  }

  @Test
  void matches_expenseRule_skipsIncomeRow() {
    BankRule r = rule("Revolut", false, true);
    r.setDirection(BankRuleDirection.EXPENSE);
    assertTrue(BankMatchRule.matches(r, "Revolut transfer", Transaction.Type.EXPENSE));
    assertFalse(BankMatchRule.matches(r, "Revolut transfer", Transaction.Type.INCOME));
  }

  @Test
  void matches_bothDirection_matchesBothTypes() {
    BankRule r = rule("Revolut", false, true);
    r.setDirection(BankRuleDirection.BOTH);
    assertTrue(BankMatchRule.matches(r, "Revolut", Transaction.Type.INCOME));
    assertTrue(BankMatchRule.matches(r, "Revolut", Transaction.Type.EXPENSE));
  }

  @Test
  void matches_nullDirection_treatedAsBoth() {
    BankRule r = rule("Revolut", false, true);
    r.setDirection(null);
    assertTrue(BankMatchRule.matches(r, "Revolut", Transaction.Type.INCOME));
    assertTrue(BankMatchRule.matches(r, "Revolut", Transaction.Type.EXPENSE));
  }

  @Test
  void matches_defaultDirection_isBoth() {
    assertEquals(BankRuleDirection.BOTH, rule("x", false, true).getDirection());
  }
}
