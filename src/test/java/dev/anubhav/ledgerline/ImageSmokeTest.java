package dev.anubhav.ledgerline;

import static org.assertj.core.api.Assertions.assertThat;

import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.MACSigner;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Duration;
import java.util.UUID;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.testcontainers.DockerClientFactory;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.Network;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.images.builder.ImageFromDockerfile;
import org.testcontainers.postgresql.PostgreSQLContainer;

/**
 * Builds the production image from the Dockerfile and the built jar, runs it against
 * Postgres 16, and checks it migrates, reports healthy, accepts a signed request, and is
 * under 200 MB. Run with ./gradlew smokeTest (needs Docker).
 */
@Tag("smoke")
class ImageSmokeTest {
    static final String SECRET = "smoke-test-secret-smoke-test-secret-0123";

    @Test
    void theImageStartsMigratesServesAndIsSmall() throws Exception {
        var image = new ImageFromDockerfile("ledgerline-smoke", false)
                .withFileFromPath("Dockerfile", Path.of("Dockerfile"))
                .withFileFromPath("build/libs/ledgerline.jar", Path.of("build/libs/ledgerline.jar"));
        String imageName = image.get();
        long bytes = DockerClientFactory.instance()
                .client()
                .inspectImageCmd(imageName)
                .exec()
                .getSize();
        System.out.printf("image %s is %.1f MB%n", imageName, bytes / 1_000_000.0);
        assertThat(bytes).isLessThan(200_000_000L);

        try (Network net = Network.newNetwork();
                var db = new PostgreSQLContainer("postgres:16-alpine")
                        .withNetwork(net)
                        .withNetworkAliases("db");
                var app = new GenericContainer<>(imageName)) {
            db.start();
            app.withNetwork(net)
                    .withExposedPorts(8080)
                    .withEnv("DATABASE_URL", "jdbc:postgresql://db:5432/" + db.getDatabaseName())
                    .withEnv("MIGRATION_DB_USER", db.getUsername())
                    .withEnv("MIGRATION_DB_PASSWORD", db.getPassword())
                    .withEnv("APP_DB_PASSWORD", "smoke-app-password")
                    .withEnv("JWT_SECRET", SECRET)
                    .waitingFor(Wait.forHttp("/actuator/health/readiness").forStatusCode(200))
                    .withStartupTimeout(Duration.ofMinutes(2))
                    .start();

            String base = "http://" + app.getHost() + ":" + app.getMappedPort(8080);
            HttpClient http = HttpClient.newHttpClient();
            var res = http.send(
                    HttpRequest.newBuilder(URI.create(base + "/accounts"))
                            .header("Authorization", "Bearer " + token(UUID.randomUUID()))
                            .header("Content-Type", "application/json")
                            .POST(
                                    HttpRequest.BodyPublishers.ofString(
                                            "{\"code\":\"1000\",\"name\":\"Bank\",\"type\":\"ASSET\",\"currency\":\"INR\",\"allowNegative\":true}"))
                            .build(),
                    HttpResponse.BodyHandlers.ofString());
            assertThat(res.statusCode()).as(res.body()).isEqualTo(201);
            var metrics = http.send(
                    HttpRequest.newBuilder(URI.create(base + "/actuator/prometheus"))
                            .build(),
                    HttpResponse.BodyHandlers.ofString());
            assertThat(metrics.body()).contains("jvm_memory_used_bytes");
            assertThat(app.getLogs()).contains("\"ecs\":{\"version\""); // structured ECS JSON logs
        }
    }

    static String token(UUID tenant) throws Exception {
        var jwt = new SignedJWT(
                new JWSHeader(JWSAlgorithm.HS256),
                new JWTClaimsSet.Builder()
                        .subject("smoke")
                        .claim("tenant_id", tenant.toString())
                        .expirationTime(new java.util.Date(System.currentTimeMillis() + 600_000))
                        .build());
        jwt.sign(new MACSigner(SECRET.getBytes(StandardCharsets.UTF_8)));
        return jwt.serialize();
    }
}
