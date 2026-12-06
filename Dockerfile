# Build the jar first: ./gradlew bootJar. The image copies it rather than compiling inside Docker.

# 1. A trimmed Java runtime with only the modules Spring Boot and the Postgres driver use.
FROM eclipse-temurin:21-jdk-alpine AS jre
RUN jlink \
      --add-modules java.base,java.compiler,java.desktop,java.instrument,java.management,java.naming,java.net.http,java.prefs,java.rmi,java.scripting,java.security.jgss,java.security.sasl,java.sql,java.xml,jdk.crypto.ec,jdk.management,jdk.unsupported,jdk.zipfs \
      --strip-debug --no-header-files --no-man-pages --compress=zip-6 \
      --output /jre

# 2. Split the jar into layers: dependencies change rarely, application classes on every
#    commit, so a rebuild only replaces the small top layer.
FROM eclipse-temurin:21-jre-alpine AS layers
WORKDIR /work
COPY build/libs/ledgerline.jar app.jar
RUN java -Djarmode=tools -jar app.jar extract --layers --launcher --destination extracted

# 3. Runtime: Alpine + the trimmed JRE + the layers, running as a non-root user.
FROM alpine:3.21
RUN addgroup -S app && adduser -S app -G app
ENV JAVA_HOME=/opt/jre PATH=/opt/jre/bin:$PATH
COPY --from=jre /jre /opt/jre
WORKDIR /app
COPY --from=layers /work/extracted/dependencies/ ./
COPY --from=layers /work/extracted/spring-boot-loader/ ./
COPY --from=layers /work/extracted/snapshot-dependencies/ ./
COPY --from=layers /work/extracted/application/ ./
USER app
EXPOSE 8080
# --launcher unpacked the jar; JarLauncher starts it from the layered directory.
ENTRYPOINT ["java", "-XX:MaxRAMPercentage=75", "org.springframework.boot.loader.launch.JarLauncher"]
