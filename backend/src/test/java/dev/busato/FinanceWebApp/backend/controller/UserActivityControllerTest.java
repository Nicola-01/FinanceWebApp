package dev.busato.FinanceWebApp.backend.controller;

import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import dev.busato.FinanceWebApp.backend.dto.UserActivityResponse;
import dev.busato.FinanceWebApp.backend.exceptions.UserNotFoundException;
import dev.busato.FinanceWebApp.backend.service.UserActivityService;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

@SpringBootTest
@ActiveProfiles("test")
@AutoConfigureMockMvc
class UserActivityControllerTest {

  @org.springframework.beans.factory.annotation.Autowired private MockMvc mockMvc;

  @MockitoBean private UserActivityService userActivityService;

  private static final String PATH = "/api/admin/management/users/{id}/activity";

  @Test
  @WithMockUser(
      username = "admin",
      roles = {"ADMIN"})
  void getActivity_AsAdmin_ReturnsStats() throws Exception {
    UUID id = UUID.randomUUID();
    when(userActivityService.getActivity(id))
        .thenReturn(new UserActivityResponse(1, 3, 2, 1, 0, 0, null, null, 0, 0.0, List.of()));

    mockMvc
        .perform(get(PATH, id))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.walletsOwned").value(1))
        .andExpect(jsonPath("$.totalTransactions").value(3))
        .andExpect(jsonPath("$.manualCount").value(2))
        .andExpect(jsonPath("$.bulkImportedCount").value(0));
  }

  @Test
  @WithMockUser(
      username = "simpleUser",
      roles = {"USER"})
  void getActivity_AsSimpleUser_ShouldBeForbidden() throws Exception {
    mockMvc.perform(get(PATH, UUID.randomUUID())).andExpect(status().isForbidden());
  }

  @Test
  @WithMockUser(
      username = "admin",
      roles = {"ADMIN"})
  void getActivity_UnknownUser_ShouldReturn404() throws Exception {
    UUID id = UUID.randomUUID();
    when(userActivityService.getActivity(id)).thenThrow(new UserNotFoundException(id));

    mockMvc.perform(get(PATH, id)).andExpect(status().isNotFound());
  }
}
