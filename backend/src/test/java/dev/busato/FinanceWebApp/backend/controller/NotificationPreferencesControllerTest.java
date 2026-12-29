package dev.busato.FinanceWebApp.backend.controller;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import dev.busato.FinanceWebApp.backend.dto.NotificationPreferencesRequest;
import dev.busato.FinanceWebApp.backend.dto.NotificationPreferencesResponse;
import dev.busato.FinanceWebApp.backend.service.NotificationPreferenceService;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.http.MediaType;

@WebMvcTest(
    controllers = NotificationPreferencesController.class,
    excludeAutoConfiguration = {
      org.springframework.boot.security.autoconfigure.web.servlet
          .ServletWebSecurityAutoConfiguration.class
    })
class NotificationPreferencesControllerTest extends BaseWebMvcTest {

  @org.springframework.test.context.bean.override.mockito.MockitoBean
  private NotificationPreferenceService notificationPreferenceService;

  @Test
  void getPreferences_Returns200() throws Exception {
    when(notificationPreferenceService.getPreferences(mockUser.getId()))
        .thenReturn(
            NotificationPreferencesResponse.builder()
                .invites(true)
                .monthlyReport(false)
                .wallets(List.of())
                .build());

    mockMvc
        .perform(get("/api/users/me/notification-preferences"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.invites").value(true))
        .andExpect(jsonPath("$.monthlyReport").value(false));
  }

  @Test
  void updatePreferences_Returns204AndDelegates() throws Exception {
    NotificationPreferencesRequest request =
        NotificationPreferencesRequest.builder().invites(true).monthlyReport(true).build();

    mockMvc
        .perform(
            put("/api/users/me/notification-preferences")
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(request)))
        .andExpect(status().isNoContent());

    verify(notificationPreferenceService)
        .updatePreferences(eq(mockUser.getId()), any(NotificationPreferencesRequest.class));
  }
}
