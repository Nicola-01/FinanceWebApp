package dev.busato.FinanceWebApp.backend.model;

/** Which bank movements a rule applies to: money in (INCOME), money out (EXPENSE), or both. */
public enum BankRuleDirection {
  BOTH,
  INCOME,
  EXPENSE
}
