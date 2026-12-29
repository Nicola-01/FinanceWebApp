package dev.busato.FinanceWebApp.backend.mappers;

import dev.busato.FinanceWebApp.backend.dto.PatCreateResponse;
import dev.busato.FinanceWebApp.backend.dto.PatResponse;
import dev.busato.FinanceWebApp.backend.dto.WalletPermission;
import dev.busato.FinanceWebApp.backend.model.PersonalAccessToken;
import java.util.Collections;
import java.util.List;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

@Component
public class PatMapper {

  private static final ObjectMapper objectMapper = new ObjectMapper();

  /** Maps entity → creation response (includes the plain token, shown once). */
  public PatCreateResponse toCreateResponse(PersonalAccessToken entity, String plainToken) {
    return PatCreateResponse.builder()
        .id(entity.getId())
        .name(entity.getName())
        .plainToken(plainToken)
        .tokenPrefix(entity.getTokenPrefix())
        .walletPermissions(parseWalletPermissions(entity.getWalletPermissions()))
        .createdAt(entity.getCreatedAt())
        .expiresAt(entity.getExpiresAt())
        .build();
  }

  /** Maps entity → list response (no plain token). */
  public PatResponse toResponse(PersonalAccessToken entity) {
    return PatResponse.builder()
        .id(entity.getId())
        .name(entity.getName())
        .tokenPrefix(entity.getTokenPrefix())
        .walletPermissions(parseWalletPermissions(entity.getWalletPermissions()))
        .createdAt(entity.getCreatedAt())
        .expiresAt(entity.getExpiresAt())
        .lastUsedAt(entity.getLastUsedAt())
        .paused(entity.isPaused())
        .build();
  }

  /** Deserializes the JSON wallet permissions string into a typed list. */
  public List<WalletPermission> parseWalletPermissions(String json) {
    if (json == null || json.isBlank()) return Collections.emptyList();
    try {
      return objectMapper.readValue(json, new TypeReference<>() {});
    } catch (JacksonException e) {
      throw new RuntimeException("Failed to parse wallet permissions JSON", e);
    }
  }

  /** Serializes wallet permissions list to a JSON string for DB storage. */
  public String serializeWalletPermissions(List<WalletPermission> permissions) {
    if (permissions == null || permissions.isEmpty()) return "[]";
    try {
      return objectMapper.writeValueAsString(permissions);
    } catch (JacksonException e) {
      throw new RuntimeException("Failed to serialize wallet permissions", e);
    }
  }
}
