package dev.busato.FinanceWebApp.backend.dto;

import dev.busato.FinanceWebApp.backend.model.Transaction;
import java.math.BigDecimal;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/** Body of the fill-amount call for a pending transaction ({@code amountPending = true}). */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class TransactionFillRequest {
  /** Amount in the transaction's original currency (wallet currency when none is set). */
  private BigDecimal originalAmount;

  /**
   * Optional income/expense direction to record at fill time. When {@code null} the transaction
   * keeps the type inherited from its subscription.
   */
  private Transaction.Type type;
}
