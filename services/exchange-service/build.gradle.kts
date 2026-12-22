plugins {
    java
    jacoco
    id("org.springframework.boot") version "4.0.9"
    id("io.spring.dependency-management") version "1.1.7"
    id("org.jooq.jooq-codegen-gradle") version "3.19.24"
}

group = "io.lolance"
version = "0.0.1-SNAPSHOT"

java {
    toolchain {
        languageVersion = JavaLanguageVersion.of(25)
    }
}

repositories {
    mavenCentral()
}

// Jackson 2 databind remains on the tree ONLY via flyway-core 11.14.1
// (its JacksonConfigurationExtension needs com.fasterxml at runtime;
// excluding it breaks Flyway/Spring context startup — verified by test).
// Application code must not use it: SourceHygieneTest scans src for
// com.fasterxml imports. jjwt uses Gson (see below), not Jackson 2.
// NOTE: com.fasterxml.jackson.core:jackson-annotations 2.x also remains —
// tools.jackson databind 3.x itself depends on it; it is not Jackson 2 code.

dependencies {
    implementation("io.lolance:contracts:0.1.0-SNAPSHOT")

    implementation("org.springframework.boot:spring-boot-starter-webmvc")
    implementation("org.springframework.boot:spring-boot-starter-websocket")
    implementation("org.springframework.boot:spring-boot-starter-validation")
    implementation("org.springframework.boot:spring-boot-starter-actuator")
    implementation("org.springframework.boot:spring-boot-starter-security")
    implementation("org.springframework.boot:spring-boot-starter-jooq")
    implementation("org.springframework.boot:spring-boot-starter-data-redis")
    implementation("org.springframework.boot:spring-boot-starter-mail")
    implementation("org.springframework.boot:spring-boot-starter-flyway")
    implementation("org.springframework.kafka:spring-kafka")
    implementation("org.springframework.boot:spring-boot-starter-kafka")

    implementation("org.flywaydb:flyway-database-postgresql")

    implementation("io.jsonwebtoken:jjwt-api:0.12.6")
    runtimeOnly("io.jsonwebtoken:jjwt-impl:0.12.6")
    // Gson-backed JWT serializer instead of jjwt-jackson: jjwt-jackson pulls
    // Jackson 2 (com.fasterxml.jackson), which must not coexist with Jackson 3.
    runtimeOnly("io.jsonwebtoken:jjwt-gson:0.12.6")

    runtimeOnly("org.postgresql:postgresql")
    runtimeOnly("io.micrometer:micrometer-registry-prometheus")

    implementation("io.micrometer:micrometer-tracing-bridge-otel")
    implementation("io.opentelemetry:opentelemetry-exporter-otlp")
    implementation("org.springdoc:springdoc-openapi-starter-webmvc-ui:3.3.0")

    jooqCodegen("org.postgresql:postgresql")

    testImplementation("org.springframework.boot:spring-boot-starter-test")
    testImplementation("org.springframework.boot:spring-boot-testcontainers")
    testImplementation("org.springframework.security:spring-security-test")
    testImplementation("org.springframework.kafka:spring-kafka-test")
    testImplementation("org.testcontainers:testcontainers-junit-jupiter")
    testImplementation("org.testcontainers:testcontainers-postgresql")
    testImplementation("org.testcontainers:testcontainers-kafka")
    testImplementation("net.jqwik:jqwik:1.9.3")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
}

jooq {
    configuration {
        logging = org.jooq.meta.jaxb.Logging.WARN
        jdbc {
            driver = "org.postgresql.Driver"
            // Codegen introspects a live DB at compile time. Env vars override the
            // localhost dev defaults below so CI/dev can point at another Postgres.
            url = System.getenv("DB_URL") ?: "jdbc:postgresql://localhost:5432/exchange"
            user = System.getenv("DB_USER") ?: "exchange"
            password = System.getenv("DB_PASSWORD") ?: "exchange"
        }
        generator {
            name = "org.jooq.codegen.DefaultGenerator"
            database {
                name = "org.jooq.meta.postgres.PostgresDatabase"
                inputSchema = "public"
                excludes = "flyway_schema_history|citext_.*|regexp_.*|max|md5|replace|split_part|strpos|textic.*|translate"
            }
            generate {
                isRecords = true
                isPojos = true
                isFluentSetters = true
                isJavaTimeTypes = true
            }
            target {
                packageName = "io.lolance.exchange.infrastructure.jooq"
                directory = "build/generated-src/jooq/main"
            }
        }
    }
}

tasks.named("compileJava") {
    dependsOn(tasks.named("jooqCodegen"))
}

tasks.bootJar {
    archiveFileName.set("exchange-service.jar")
}

tasks.withType<Test> {
    useJUnitPlatform()
    finalizedBy(tasks.jacocoTestReport)
    // Test-only strong dummy secrets (distinct, >=32 bytes) so Spring contexts start
    // without real env secrets. Never used outside tests.
    systemProperty("exchange.security.internal-token", "test-internal-token-test-token-123456789")
    systemProperty("exchange.security.admin-token", "test-admin-token-test-token-1234567890")
    systemProperty("exchange.security.jwt.secret", "test-secret-test-secret-test-secret-32")
    systemProperty("exchange.auth.code-secret", "test-auth-code-secret-test-secret-32")
}

tasks.jacocoTestReport {
    dependsOn(tasks.test)
    reports {
        xml.required = true
        html.required = true
    }
    classDirectories.setFrom(
        files(classDirectories.files.map {
            fileTree(it) {
                exclude("io/lolance/exchange/infrastructure/jooq/**")
            }
        })
    )
}

tasks.jacocoTestCoverageVerification {
    dependsOn(tasks.test)
    classDirectories.setFrom(tasks.jacocoTestReport.get().classDirectories)
    violationRules {
        rule {
            limit {
                counter = "LINE"
                // Measured 2026-12-14 after Phases 5-7: LINE coverage 2204/2666 = 0.8267.
                // Threshold 0.80 with headroom below current coverage.
                minimum = "0.80".toBigDecimal()
            }
        }
    }
}

// Wire coverage verification into `check` (Phase 7 CI gate): previously
// jacocoTestCoverageVerification existed but was not reachable from check,
// so CI ran only `test` and never enforced the threshold.
tasks.named("check") {
    dependsOn(tasks.named("jacocoTestCoverageVerification"))
}
