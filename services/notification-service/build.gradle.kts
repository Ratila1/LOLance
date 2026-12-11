plugins {
    id("java")
    id("kotlin")
    id("org.springframework.boot")
    id("io.spring.dependency-management")
    id("org.flywaydb.flyway")
    id("org.jooq")
}

dependencies {
    implementation(platform("org.springframework.boot:spring-boot-dependencies:4.0.0-M3"))
    implementation(platform("com.fasterxml.jackson:jackson-bom:2.18.0"))
    implementation(platform("io.micrometer:micrometer-bom:1.14.0"))
    implementation(platform("org.testcontainers:testcontainers-bom:1.20.3"))

    // Spring Boot
    implementation("org.springframework.boot:spring-boot-starter-webmvc")
    implementation("org.springframework.boot:spring-boot-starter-actuator")
    implementation("org.springframework.boot:spring-boot-starter-validation")
    implementation("org.springframework.boot:spring-boot-starter-jdbc")
    implementation("org.springframework.boot:spring-boot-starter-flyway")
    implementation("org.springframework.boot:spring-boot-starter-jooq")
    implementation("org.springframework.kafka:spring-kafka")
    implementation("org.springframework.boot:spring-boot-starter-amqp")
    implementation("org.springdoc:springdoc-openapi-starter-webmvc-ui:2.6.0")

    // Database
    implementation("org.postgresql:postgresql:42.7.4")

    // Rate limiting
    implementation("com.bucket4j:bucket4j-jdk17-core:8.12.0")

    // Resilience
    implementation("io.github.resilience4j:resilience4j-circuitbreaker:2.2.0")
    implementation("io.github.resilience4j:resilience4j-micrometer:2.2.0")

    // Caching
    implementation("com.github.ben-manes.caffeine:caffeine:3.1.8")

    // Observability
    implementation("io.micrometer:micrometer-registry-prometheus")
    implementation("io.micrometer:micrometer-tracing-bridge-otel")
    implementation("io.opentelemetry:opentelemetry-exporter-otlp:1.44.0")

    // Project dependencies
    implementation(project(":contracts"))

    // Test
    testImplementation("org.springframework.boot:spring-boot-starter-test")
    testImplementation("org.springframework.kafka:spring-kafka-test")
    testImplementation("org.springframework.amqp:spring-rabbit-test")
    testImplementation("org.testcontainers:testcontainers:1.20.3")
    testImplementation("org.testcontainers:junit-jupiter:1.20.3")
    testImplementation("org.testcontainers:postgresql:1.20.3")
    testImplementation("org.testcontainers:kafka:1.20.3")
    testImplementation("org.testcontainers:rabbitmq:1.20.3")
    testImplementation("com.github.tomakehurst:wiremock-jre8-standalone:3.5.4")
    testImplementation("org.assertj:assertj-core:3.26.3")
    testImplementation("org.junit.jupiter:junit-jupiter:5.11.0")
    testImplementation("org.mockito:mockito-junit-jupiter:5.14.2")
    testImplementation("org.springframework.boot:spring-boot-testcontainers")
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
        exceptionFormat = "full"
    }
    systemProperty("spring.profiles.active", "test")
}

flyway {
    locations = listOf("db/migration")
}

jooq {
    version.set("3.19.8")
    edition.set(nu.studer.gradle.jooq.JooqEdition.OSS)
    configurations {
        create("main") {
            generateSchemaSourceOnCompilation.set(true)
            jooqConfiguration.apply {
                jdbc.apply {
                    driverClassName.set("org.postgresql.Driver")
                    url.set("jdbc:postgresql://localhost:5432/notification")
                    username.set("lolance")
                    password.set("lolance")
                }
                generator.apply {
                    database.apply {
                        name.set("org.jooq.meta.postgres.PostgresDatabase")
                        inputSchema.set("public")
                        includes.set(".*")
                        excludes.set("")
                    }
                    generate.apply {
                        records.set(true)
                        pojos.set(false)
                        interfaces.set(false)
                        daos.set(false)
                        deprecated.set(false)
                    }
                    target.apply {
                        packageName.set("io.lolance.notification.db")
                        directory.set("build/generated/src/jooq/main")
                    }
                }
            }
        }
    }
}