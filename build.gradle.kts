buildscript {
    repositories {
        mavenCentral()
        gradlePluginPortal()
    }
    dependencies {
        classpath("org.jetbrains.kotlin:kotlin-gradle-plugin:2.0.0")
        classpath("nu.studer.jooq:nu.studer.jooq.gradle.plugin:10.2.1")
    }
}

plugins {
    id("java")
    id("org.springframework.boot") version "4.0.0-M3" apply false
    id("io.spring.dependency-management") version "1.1.6" apply false
    id("org.flywaydb.flyway") version "11.3.0" apply false
    id("nu.studer.jooq") version "10.2.1" apply false
    id("com.diffplug.eclipse.apt") version "3.44.0" apply false
}

allprojects {
    group = "io.lolance"
    version = "0.1.0-SNAPSHOT"

    repositories {
        mavenCentral()
        gradlePluginPortal()
        maven { url = uri("https://repo.spring.io/milestone") }
    }
}

subprojects {
    apply(plugin = "java")
    apply(plugin = "kotlin")

    java {
        toolchain {
            languageVersion = JavaLanguageVersion.of(25)
        }
    }

    tasks.withType<JavaCompile> {
        options.compilerArgs.addAll(listOf("-Xlint:unchecked", "-Xlint:deprecation", "-parameters"))
    }

    tasks.withType<Test> {
        useJUnitPlatform()
        testLogging {
            events("passed", "skipped", "failed", "standardOut", "standardError")
            exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL
        }
    }
}

java {
    toolchain {
        languageVersion = JavaLanguageVersion.of(25)
    }
    sourceCompatibility = JavaVersion.VERSION_25
    targetCompatibility = JavaVersion.VERSION_25
}