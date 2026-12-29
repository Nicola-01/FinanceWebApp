package dev.busato.FinanceWebApp.backend.dto;

import jakarta.validation.constraints.NotBlank;
import java.time.Instant;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class TagRequest {
  @NotBlank(message = "Name is required")
  private String name;

  private String icon;
  private String colorHex;
  //    private String description;
  private String parentName;

  /** Null = unchanged on update (false on create). */
  private Boolean investment;

  /** updatedAt the offline edit was based on; server rejects with 409 if newer. */
  private Instant baseUpdatedAt;
}
