package dev.busato.FinanceWebApp.backend.controller;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import dev.busato.FinanceWebApp.backend.dto.TransactionBulkResponse;
import dev.busato.FinanceWebApp.backend.dto.TransactionFillRequest;
import dev.busato.FinanceWebApp.backend.dto.TransactionRequest;
import dev.busato.FinanceWebApp.backend.dto.TransactionResponse;
import dev.busato.FinanceWebApp.backend.service.TransactionService;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.http.MediaType;

@WebMvcTest(
    controllers = TransactionController.class,
    excludeAutoConfiguration = {
      org.springframework.boot.security.autoconfigure.web.servlet
          .ServletWebSecurityAutoConfiguration.class
    })
class TransactionControllerTest extends BaseWebMvcTest {

  @org.springframework.test.context.bean.override.mockito.MockitoBean
  private TransactionService transactionService;

  @Test
  void getTransactions_ShouldReturn200() throws Exception {
    UUID walletId = UUID.randomUUID();
    TransactionResponse mockResponse = TransactionResponse.builder().name("Lunch").build();

    when(transactionService.getTransactionsByWalletID(eq(walletId), any(UUID.class)))
        .thenReturn(List.of(mockResponse));

    mockMvc
        .perform(get("/api/transactions/{walletID}", walletId))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$[0].name").value("Lunch"));
  }

  @Test
  void createTransaction_ShouldReturn200() throws Exception {
    UUID walletId = UUID.randomUUID();
    TransactionRequest request = TransactionRequest.builder().name("Lunch").build();
    TransactionResponse mockResponse = TransactionResponse.builder().name("Lunch").build();

    when(transactionService.createTransaction(
            any(TransactionRequest.class), eq(walletId), any(UUID.class)))
        .thenReturn(mockResponse);

    mockMvc
        .perform(
            post("/api/transactions/{walletID}", walletId)
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(request)))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.name").value("Lunch"));
  }

  @Test
  void createTransaction_WithInvalidPayload_ShouldReturn400() throws Exception {
    UUID walletId = UUID.randomUUID();
    TransactionRequest request = TransactionRequest.builder().build(); // Missing name

    mockMvc
        .perform(
            post("/api/transactions/{walletID}", walletId)
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(request)))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.title").value("Validation Error"))
        .andExpect(jsonPath("$.detail").value("Invalid input data"));
  }

  @Test
  void createTransactionsBulk_ShouldReturn200() throws Exception {
    UUID walletId = UUID.randomUUID();
    TransactionRequest r1 = TransactionRequest.builder().name("Lunch").build();
    TransactionRequest r2 = TransactionRequest.builder().name("Dinner").build();

    when(transactionService.createTransactionsBulk(anyList(), eq(walletId), any(UUID.class)))
        .thenReturn(
            TransactionBulkResponse.builder()
                .created(List.of(TransactionResponse.builder().name("Lunch").build()))
                .updated(List.of(TransactionResponse.builder().name("Dinner").build()))
                .autoCreatedTags(List.of())
                .build());

    mockMvc
        .perform(
            post("/api/transactions/{walletID}/bulk", walletId)
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(List.of(r1, r2))))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.created[0].name").value("Lunch"))
        .andExpect(jsonPath("$.updated[0].name").value("Dinner"));

    verify(transactionService).createTransactionsBulk(anyList(), eq(walletId), any(UUID.class));
  }

  @Test
  void updateTransaction_ShouldReturn200() throws Exception {
    UUID walletId = UUID.randomUUID();
    UUID transactionId = UUID.randomUUID();
    TransactionRequest request = TransactionRequest.builder().name("Dinner").build();
    TransactionResponse mockResponse = TransactionResponse.builder().name("Dinner").build();

    when(transactionService.updateTransaction(
            eq(transactionId), any(TransactionRequest.class), eq(walletId), any(UUID.class)))
        .thenReturn(mockResponse);

    mockMvc
        .perform(
            put("/api/transactions/{walletID}/{transactionID}", walletId, transactionId)
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(request)))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.name").value("Dinner"));
  }

  @Test
  void fillTransactionAmount_ShouldReturn200() throws Exception {
    UUID walletId = UUID.randomUUID();
    UUID transactionId = UUID.randomUUID();
    TransactionResponse mockResponse = TransactionResponse.builder().name("Salary").build();

    when(transactionService.fillTransactionAmount(
            eq(transactionId), any(TransactionFillRequest.class), eq(walletId), any(UUID.class)))
        .thenReturn(mockResponse);

    mockMvc
        .perform(
            put("/api/transactions/{walletID}/{transactionID}/amount", walletId, transactionId)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"originalAmount\": 2450.00}"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.name").value("Salary"));

    verify(transactionService)
        .fillTransactionAmount(
            eq(transactionId), any(TransactionFillRequest.class), eq(walletId), any(UUID.class));
  }

  @Test
  void deleteTransaction_ShouldReturn204() throws Exception {
    UUID walletId = UUID.randomUUID();
    UUID transactionId = UUID.randomUUID();

    mockMvc
        .perform(delete("/api/transactions/{walletID}/{transactionID}", walletId, transactionId))
        .andExpect(status().isNoContent());

    verify(transactionService)
        .deleteTransaction(eq(transactionId), eq(walletId), any(UUID.class), isNull());
  }

  @Test
  void deleteTransaction_WithBaseUpdatedAt_ForwardsItToService() throws Exception {
    UUID walletId = UUID.randomUUID();
    UUID transactionId = UUID.randomUUID();
    java.time.Instant baseUpdatedAt = java.time.Instant.parse("2026-07-08T10:00:00Z");

    mockMvc
        .perform(
            delete("/api/transactions/{walletID}/{transactionID}", walletId, transactionId)
                .param("baseUpdatedAt", baseUpdatedAt.toString()))
        .andExpect(status().isNoContent());

    verify(transactionService)
        .deleteTransaction(eq(transactionId), eq(walletId), any(UUID.class), eq(baseUpdatedAt));
  }
}
