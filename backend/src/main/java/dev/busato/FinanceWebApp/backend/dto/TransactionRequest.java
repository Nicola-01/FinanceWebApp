package dev.busato.FinanceWebApp.backend.dto;

import jakarta.validation.constraints.NotBlank;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class TransactionRequest {
  /** Optional client-generated id (offline-created entities); honored on insert. */
  private UUID id;

  @NotBlank(message = "Name is required")
  private String name;

  private String tag;

  private UUID subscriptionId;

  private BigDecimal amount;
  private BigDecimal originalAmount;
  private String originalCurrency;
  private BigDecimal exchangeValue;

  private String type;
  private String notes;

  private LocalDate transactionDate;

  /** updatedAt the offline edit was based on; server rejects with 409 if newer. */
  private Instant baseUpdatedAt;
}
