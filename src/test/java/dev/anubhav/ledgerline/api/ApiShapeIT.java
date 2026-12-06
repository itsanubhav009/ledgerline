package dev.anubhav.ledgerline.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.web.bind.annotation.RequestMethod;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.SerializationFeature;

class ApiShapeIT extends ApiTest {
    // Actuator registers a second handler mapping for its endpoints; ask for the main one by name.
    @Autowired
    @Qualifier("requestMappingHandlerMapping")
    RequestMappingHandlerMapping mappings;

    /** I3: the API offers no way to change or remove history. */
    @Test
    void noEndpointCanUpdateOrDeleteAnything() {
        var mutating = mappings.getHandlerMethods().keySet().stream()
                .flatMap(info -> info.getMethodsCondition().getMethods().stream()
                        .filter(m -> m == RequestMethod.PUT || m == RequestMethod.PATCH || m == RequestMethod.DELETE)
                        .map(m -> m + " " + info.getPatternValues()))
                .toList();
        assertThat(mutating).isEmpty();
    }

    /**
     * The OpenAPI document is generated from the code and committed in docs/openapi.json.
     * If they differ, the API changed without its contract being reviewed: the test fails.
     * Regenerate with: ./gradlew test --tests '*ApiShapeIT' -DupdateOpenApi=true
     */
    @Test
    void committedOpenApiMatchesTheCode() throws Exception {
        String raw = mvc.perform(get("/v3/api-docs"))
                .andExpect(status().isOk())
                .andReturn()
                .getResponse()
                .getContentAsString();
        ObjectMapper json = new ObjectMapper();
        String pretty = json.writer(SerializationFeature.INDENT_OUTPUT)
                .writeValueAsString(json.readTree(raw))
                .replaceAll("\"url\" : \"http://localhost:\\d*\"", "\"url\" : \"http://localhost\"");
        Path committed = Path.of("docs/openapi.json");
        if (Boolean.getBoolean("updateOpenApi") || !Files.exists(committed)) {
            Files.createDirectories(committed.getParent());
            Files.writeString(committed, pretty + "\n");
        }
        assertThat(pretty + "\n").isEqualTo(Files.readString(committed));
    }
}
