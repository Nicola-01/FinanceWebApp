package dev.busato.FinanceWebApp.backend.dto;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;
import tools.jackson.databind.json.JsonMapper;

/** A Lombok {@code @Builder} DTO without a public constructor cannot be read by Jackson 3. */
class RequestDeserializationTest {

  private static final JsonMapper MAPPER = JsonMapper.builderWithJackson2Defaults().build();

  @Test
  void everyRequestDtoIsDeserializable() throws Exception {
    String pkg = getClass().getPackageName();
    var classes =
        new PathMatchingResourcePatternResolver()
            .getResources("classpath*:" + pkg.replace('.', '/') + "/*Request.class");
    assertThat(classes).isNotEmpty();
    for (var c : classes) {
      Class<?> type = Class.forName(pkg + "." + c.getFilename().replace(".class", ""));
      assertThat(MAPPER.readValue("{}", type)).as(type.getSimpleName()).isNotNull();
    }
  }
}
