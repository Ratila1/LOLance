plugins {
    `java-library`
}

group = "io.lolance"
version = "0.1.0-SNAPSHOT"

repositories {
    mavenCentral()
}

dependencies {
    // Contracts expose only the annotations/validation API needed by the records.
    // JSON databind implementations stay in the services (Jackson 3 or Jackson 2).
    api("com.fasterxml.jackson.core:jackson-annotations:2.18.0")
    api("jakarta.validation:jakarta.validation-api:3.1.0")

    testImplementation("tools.jackson.core:jackson-databind:3.1.4")
    testImplementation(platform("com.fasterxml.jackson:jackson-bom:2.18.0"))
    testImplementation("com.fasterxml.jackson.core:jackson-databind")
    testImplementation("com.fasterxml.jackson.datatype:jackson-datatype-jsr310")
    testImplementation("org.junit.jupiter:junit-jupiter:6.0.3")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher:6.0.3")
    testImplementation("org.assertj:assertj-core:3.26.3")
}

java {
    toolchain {
        languageVersion = JavaLanguageVersion.of(25)
    }
    withJavadocJar()
    withSourcesJar()
}

sourceSets {
    test {
        resources.srcDir("fixtures")
    }
}

tasks.withType<Test>().configureEach {
    useJUnitPlatform()
}
