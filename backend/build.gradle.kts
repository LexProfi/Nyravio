/*
 * Nyravio — Open-Source AI Workspace
 *
 * Copyright (c) 2026 Aleksandr Listopad.
 * Developed by EvaCortex Lab.
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * You may not use this file except in compliance with the License.
 * You may obtain a copy of the License at:
 *
 *     https://www.apache.org/licenses/LICENSE-2.0
 *
 * SPDX-License-Identifier: Apache-2.0
 */
plugins {
    java
    jacoco
    id("org.springframework.boot") version "4.1.3"
    id("io.spring.dependency-management") version "1.1.7"
    id("org.cyclonedx.bom") version "2.3.0"
}

extra["tomcat.version"] = "11.0.30"

group = "ai.evacortex.nyravio"
version = findProperty("releaseVersion")?.toString() ?: "0.0.1-SNAPSHOT"

java {
    toolchain {
        languageVersion = JavaLanguageVersion.of(21)
    }
}

repositories {
    mavenCentral()
    maven { url = uri("https://build.shibboleth.net/maven/releases/") }
}

dependencies {
    implementation("org.springframework.boot:spring-boot-starter-web")
    implementation("org.springframework.boot:spring-boot-starter-data-jpa")
    implementation("org.springframework.boot:spring-boot-starter-security")
    implementation("org.springframework.boot:spring-boot-starter-validation")
    implementation("org.springframework.boot:spring-boot-starter-mail")
    implementation("org.springframework.boot:spring-boot-starter-actuator")
    implementation("org.springframework.boot:spring-boot-starter-webflux")
    // MCP outbound transport uses a policy-bound DNS resolver, not JDK DNS re-resolution.
    implementation("org.apache.httpcomponents.client5:httpclient5")

    implementation("org.springframework.boot:spring-boot-starter-flyway")
    runtimeOnly("org.flywaydb:flyway-database-postgresql")

    implementation("com.nimbusds:nimbus-jose-jwt:10.11")
    implementation("org.springframework.security:spring-security-saml2-service-provider")

    constraints {
        implementation("com.google.guava:guava:33.7.2-jre")
        implementation("org.bouncycastle:bcprov-jdk18on:1.85")
        implementation("org.bouncycastle:bcpkix-jdk18on:1.85")
        implementation("org.bouncycastle:bcutil-jdk18on:1.85")
    }

    implementation("org.jsoup:jsoup:1.24.1")
    implementation("com.pgvector:pgvector:0.1.6")
    implementation("io.github.jbellis:jvector:4.0.2")

    runtimeOnly("org.postgresql:postgresql")
    runtimeOnly("io.micrometer:micrometer-registry-prometheus")
    runtimeOnly("net.logstash.logback:logstash-logback-encoder:8.0")
    developmentOnly("com.h2database:h2")
    testRuntimeOnly("com.h2database:h2")

    testImplementation("org.springframework.boot:spring-boot-starter-test")
    testImplementation("org.springframework.security:spring-security-test")
    testImplementation("io.projectreactor:reactor-test")
}

jacoco {
    toolVersion = "0.8.14"
}

tasks.test {
    // The boundary test resolves source symbols before javac inlines constants.
    systemProperty("nyravio.mainClasspath", sourceSets.main.get().compileClasspath.asPath)
    inputs.files(sourceSets.main.get().allJava).withPathSensitivity(PathSensitivity.RELATIVE)
}

tasks.withType<Test> {
    extensions.configure<JacocoTaskExtension> {
        // Cover both production roots without instrumenting the framework and JDBC driver.
        includes = listOf("ai.evacortex.nyravio.*", "db.migration.*")
    }
    useJUnitPlatform()
    testLogging {
        events("failed")
        exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL
        showExceptions = true
        showCauses = true
        showStackTraces = true
    }
}

// ---- PostgreSQL integration tests (real PostgreSQL 16 + pgvector) ----
sourceSets {
    create("integrationTest") {
        compileClasspath += sourceSets.main.get().output + sourceSets.test.get().output
        runtimeClasspath += sourceSets.main.get().output + sourceSets.test.get().output
    }
}

configurations["integrationTestImplementation"].extendsFrom(configurations.testImplementation.get())
configurations["integrationTestRuntimeOnly"].extendsFrom(configurations.testRuntimeOnly.get())

dependencies {
    "integrationTestImplementation"(platform("org.testcontainers:testcontainers-bom:1.20.4"))
    "integrationTestImplementation"("org.testcontainers:postgresql")
    "integrationTestImplementation"("org.testcontainers:junit-jupiter")
    "integrationTestImplementation"("org.springframework.boot:spring-boot-testcontainers")
    "integrationTestRuntimeOnly"("org.postgresql:postgresql")
    "integrationTestRuntimeOnly"("org.flywaydb:flyway-database-postgresql")
}

val postgresIntegrationTest = tasks.register<Test>("postgresIntegrationTest") {
    description = "Runs integration tests against real PostgreSQL 16 + pgvector"
    group = "verification"
    testClassesDirs = sourceSets["integrationTest"].output.classesDirs
    classpath = sourceSets["integrationTest"].runtimeClasspath
    useJUnitPlatform()
    shouldRunAfter(tasks.test)
}

tasks.withType<JacocoReport>().configureEach {
    reports {
        html.required.set(true)
        xml.required.set(true)
    }
}

tasks.jacocoTestReport {
    dependsOn(tasks.test)
}

tasks.register<JacocoReport>("jacocoPostgresIntegrationTestReport") {
    dependsOn(postgresIntegrationTest)
    sourceSets(sourceSets.main.get())
    executionData(postgresIntegrationTest.get())
}

tasks.register<JacocoReport>("jacocoCombinedReport") {
    group = "verification"
    description = "Report coverage of production classes across both backend test suites"
    dependsOn(tasks.test, postgresIntegrationTest)
    sourceSets(sourceSets.main.get())
    executionData(tasks.test.get(), postgresIntegrationTest.get())
    doFirst {
        executionData.files.forEach { check(it.length() > 0) { "Missing coverage data: $it" } }
    }
}

tasks.withType<JavaCompile> {
    options.compilerArgs.addAll(listOf("-parameters", "-Xlint:deprecation"))
}

springBoot {
    mainClass = "ai.evacortex.nyravio.NyravioApplication"
}

tasks.named<org.springframework.boot.gradle.tasks.bundling.BootJar>("bootJar") {
    manifest.attributes["Implementation-Version"] = project.version.toString()
}

tasks.register("printVersion") {
    description = "Print the resolved project version (for CI version-check)"
    group = "help"
    doLast {
        println(project.version)
    }
}

tasks.named<org.cyclonedx.gradle.CycloneDxTask>("cyclonedxBom") {
    setIncludeConfigs(listOf("runtimeClasspath"))
    setProjectType("application")
    setIncludeLicenseText(true)
    setOutputFormat("json")
    setOutputName("backend-sbom")
    destination.set(layout.buildDirectory.dir("reports").map { it.asFile })
}
