plugins {
    id("java")
    id("org.springframework.boot")
    id("io.spring.dependency-management")
    id("org.flywaydb.flyway")
    id("nu.studer.jooq")
}

dependencies {
    implementation(platform("org.springframework.boot:spring-boot-dependencies:4.0.9"))
    implementation(platform("com.fasterxml.jackson:jackson-bom:2.18.0"))
    implementation(platform("org.testcontainers:testcontainers-bom:1.20.3"))

    // Spring Boot
    implementation("org.springframework.boot:spring-boot-starter-webmvc")
    implementation("org.springframework.boot:spring-boot-starter-restclient")
    implementation("org.springframework.boot:spring-boot-starter-actuator")
    implementation("org.springframework.boot:spring-boot-starter-validation")
    implementation("org.springframework.boot:spring-boot-starter-jdbc")
    implementation("org.springframework.boot:spring-boot-starter-flyway")
    // Flyway 10+ split database support into modules; without the PostgreSQL
    // module Flyway fails at startup with "Unsupported Database: PostgreSQL ...".
    implementation("org.flywaydb:flyway-database-postgresql")
    implementation("org.springframework.boot:spring-boot-starter-jooq")
    implementation("org.springframework.boot:spring-boot-starter-kafka")
    implementation("org.springframework.boot:spring-boot-starter-amqp")
    implementation("org.springdoc:springdoc-openapi-starter-webmvc-ui:3.3.0")

    // Database
    implementation("org.postgresql:postgresql:42.7.4")

    // Rate limiting
    implementation("com.bucket4j:bucket4j_jdk17-core:8.12.0")

    // Resilience
    implementation("io.github.resilience4j:resilience4j-circuitbreaker:2.2.0")
    implementation("io.github.resilience4j:resilience4j-micrometer:2.2.0")

    // Caching
    implementation("com.github.ben-manes.caffeine:caffeine:3.1.8")

    // Observability
    implementation("io.micrometer:micrometer-registry-prometheus")
    implementation("io.micrometer:micrometer-tracing-bridge-otel")
    implementation("org.springframework.boot:spring-boot-starter-opentelemetry")
    implementation("io.opentelemetry:opentelemetry-exporter-otlp")

    // Jackson 2 (notification wire DTOs / Kafka JsonSerializer). Declared explicitly:
    // :contracts exposes only jackson-annotations, so runtime databind + jsr310 modules
    // (Instant support) must come from this service's own dependency graph.
    implementation("com.fasterxml.jackson.core:jackson-databind")
    implementation("com.fasterxml.jackson.datatype:jackson-datatype-jsr310")

    // Project dependencies
    implementation(project(":contracts"))
    implementation(project(":libs:security-starter"))

    // Test
    testImplementation("org.springframework.boot:spring-boot-starter-test")
    // Boot 4 split the test slices out of the core test starter.
    testImplementation("org.springframework.boot:spring-boot-starter-webmvc-test")
    testImplementation("org.springframework.boot:spring-boot-starter-actuator-test")
    testImplementation("org.springframework.security:spring-security-test")
    testImplementation("org.springframework.kafka:spring-kafka-test")
    testImplementation("org.springframework.amqp:spring-rabbit-test")
    testImplementation("org.testcontainers:testcontainers:1.20.3")
    testImplementation("org.testcontainers:junit-jupiter:1.20.3")
    testImplementation("org.testcontainers:postgresql:1.20.3")
    testImplementation("org.testcontainers:kafka:1.20.3")
    testImplementation("org.testcontainers:rabbitmq:1.20.3")
    testImplementation("org.wiremock:wiremock-standalone:3.9.2")
    testImplementation("org.assertj:assertj-core:3.26.3")
    testImplementation("org.junit.jupiter:junit-jupiter:5.11.0")
    testImplementation("org.mockito:mockito-junit-jupiter:5.14.2")
    testImplementation("org.springframework.boot:spring-boot-testcontainers")

    // jOOQ generation dependencies
    jooqGenerator("org.postgresql:postgresql:42.7.4")
    jooqGenerator("org.jooq:jooq-meta-extensions:3.19.26")
}

java {
    toolchain {
        languageVersion = JavaLanguageVersion.of(25)
    }
}

tasks.withType<Test> {
    useJUnitPlatform()
    testLogging {
        events("passed", "skipped", "failed", "standardOut", "standardError")
        exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL
    }
    systemProperty("spring.profiles.active", "test")
    systemProperty("api.version", System.getenv("DOCKER_API_VERSION") ?: "1.40")
}

flyway {
    locations = arrayOf("db/migration")
}

jooq {
    version.set("3.19.26")
    edition.set(nu.studer.gradle.jooq.JooqEdition.OSS)
    configurations {
        create("main") {
            generateSchemaSourceOnCompilation.set(true)
            jooqConfiguration.apply {
                generator.apply {
                    database.apply {
                        // Use DDLDatabase which reads schema from SQL files
                        name = "org.jooq.meta.extensions.ddl.DDLDatabase"
                        properties.addAll(listOf(
                            org.jooq.meta.jaxb.Property().apply { key = "scripts"; value = "src/main/resources/db/migration/*.sql" },
                            org.jooq.meta.jaxb.Property().apply { key = "sort"; value = "true" },
                            // PostgreSQL folds unquoted identifiers to lowercase, so generate matching names.
                            org.jooq.meta.jaxb.Property().apply { key = "defaultNameCase"; value = "lower" }
                        ))
                        // The domain layer uses java.time.Instant everywhere; map the
                        // PostgreSQL timestamptz columns to Instant instead of OffsetDateTime
                        // so repositories do not have to convert on every call.
                        forcedTypes.addAll(listOf(
                            org.jooq.meta.jaxb.ForcedType().apply {
                                userType = "java.time.Instant"
                                includeTypes = "(?i)TIMESTAMP.*"
                                includeExpression = ".*"
                            }
                        ))
                    }
                    generate.apply {
                        isRecords = true
                        isPojos = false
                        isInterfaces = false
                        isDaos = false
                        isDeprecated = false
                    }
                    target.apply {
                        packageName = "io.lolance.notification.db"
                        directory = "build/generated/src/jooq/main"
                    }
                }
            }
        }
    }
}