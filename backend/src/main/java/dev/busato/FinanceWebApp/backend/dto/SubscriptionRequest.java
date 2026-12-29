package dev.busato.FinanceWebApp.backend.dto;

import java.math.BigDecimal;
import java.time.DayOfWeek;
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
public class SubscriptionRequest {
  /** Optional client-generated id (offline-created entities); honored on insert. */
  private UUID id;

  private String name;
  private String tag; // Nome del tag
  private BigDecimal amount;

  // Reminder subscription (no fixed amount). Boxed on purpose: null = "not specified", so
  // updates that omit it leave the flag unchanged.
  private Boolean amountPending;

  // Wallet bank rule. On update: null = unchanged; clearBankRule=true removes it (and bankDriven).
  private UUID bankRuleId;
  private Boolean clearBankRule;
  private Boolean bankDriven;

  private BigDecimal originalAmount;
  private String originalCurrency;
  private BigDecimal exchangeValue;
  private boolean autoExchangeRate;
  private String type; // INCOME, EXPENSE
  private String notes;
  private String status; // ACTIVE, PAUSED, COMPLETED

  // Regole di Schedulazione
  private LocalDate startDate;
  private String frequencyType; // DAILY, WEEKLY, MONTHLY, YEARLY
  private int frequencyInterval; // Es: ogni 1 mese, ogni 2 settimane

  // Opzioni avanzate (possono essere null)
  private Integer monthlySpecificDay;
  private boolean lastWorkingDayOfMonth;
  private Integer monthlyWorkingDay;
  private DayOfWeek monthlyWeekday;
  private Integer monthlyWeekdayOrdinal;

  // Regole di Durata
  private String duration; // FOREVER, TIMES, UNTIL
  private Integer durationTimes;
  private LocalDate durationUntil;

  /** updatedAt the offline edit was based on; server rejects with 409 if newer. */
  private Instant baseUpdatedAt;
}
