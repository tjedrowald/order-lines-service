import org.openapitools.generator.gradle.plugin.tasks.GenerateTask
import org.yaml.snakeyaml.DumperOptions
import org.yaml.snakeyaml.Yaml

buildscript {
    dependencies {
        // Reads the AsyncAPI document so its schemas can be fed to the OpenAPI model generator (see below).
        classpath("org.yaml:snakeyaml:2.5")
    }
}

plugins {
    kotlin("jvm") version "2.4.10"
    kotlin("plugin.spring") version "2.4.10"
    kotlin("plugin.jpa") version "2.4.10"
    id("org.springframework.boot") version "4.0.10"
    id("io.spring.dependency-management") version "1.1.7"
    id("org.openapi.generator") version "7.27.0"
    id("org.jmailen.kotlinter") version "5.7.0"
}

group = "nl.tjedrowald"
version = "0.1.0"

java {
    toolchain {
        languageVersion = JavaLanguageVersion.of(25)
    }
}

repositories {
    mavenCentral()
}

dependencies {
    implementation("org.springframework.boot:spring-boot-starter-webmvc")
    implementation("org.springframework.boot:spring-boot-starter-validation")
    implementation("org.springframework.boot:spring-boot-starter-actuator")
    implementation("org.springframework.boot:spring-boot-starter-data-jpa")
    implementation("org.springframework.boot:spring-boot-starter-flyway")
    implementation("org.springframework.boot:spring-boot-starter-kafka")
    implementation("org.jetbrains.kotlin:kotlin-reflect")
    implementation("tools.jackson.module:jackson-module-kotlin")

    runtimeOnly("org.postgresql:postgresql")
    runtimeOnly("org.flywaydb:flyway-database-postgresql")
    runtimeOnly("io.micrometer:micrometer-registry-prometheus")

    testImplementation("org.springframework.boot:spring-boot-starter-test")
    testImplementation("org.springframework.boot:spring-boot-starter-webmvc-test")
    testImplementation("org.jetbrains.kotlin:kotlin-test-junit5")
    testImplementation("com.tngtech.archunit:archunit-junit5:1.5.1")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
}

kotlin {
    compilerOptions {
        freeCompilerArgs.addAll("-Xjsr305=strict")
    }
}

// ---------------------------------------------------------------------------------------------------------------------
// Contract-first code generation.
//
// api/openapi.yaml  -> REST interface + DTOs the controller implements   (generated.rest.*)
// api/asyncapi.yaml -> Kafka event DTOs the consumer deserialises into   (generated.event.*)
//
// Both specs are the source of truth; nothing under build/generated is edited or committed.
// ---------------------------------------------------------------------------------------------------------------------
val basePackage = "nl.tjedrowald.orderlines"
val generatedDir = layout.buildDirectory.dir("generated")

val commonGeneratorOptions =
    mapOf(
        "dateLibrary" to "java8",
        "enumPropertyNaming" to "original",
        "useSpringBoot3" to "true",
        "documentationProvider" to "none",
        "annotationLibrary" to "none",
        "serializationLibrary" to "jackson",
    )

val generateRestApi =
    tasks.register<GenerateTask>("generateRestApi") {
        group = "contracts"
        description = "Generates the REST interface and DTOs from api/openapi.yaml"
        generatorName.set("kotlin-spring")
        inputSpec.set(file("api/openapi.yaml"))
        outputDir.set(generatedDir.map { it.dir("openapi") })
        packageName.set("$basePackage.generated.rest")
        apiPackage.set("$basePackage.generated.rest.api")
        modelPackage.set("$basePackage.generated.rest.model")
        globalProperties.set(mapOf("apis" to "", "models" to "", "supportingFiles" to "false"))
        configOptions.set(
            commonGeneratorOptions +
                mapOf(
                    "interfaceOnly" to "true",
                    "skipDefaultInterface" to "true",
                    "useTags" to "true",
                    "requestMappingMode" to "none",
                    "exceptionHandler" to "false",
                ),
        )
    }

// The OpenAPI generator cannot read AsyncAPI, but both formats keep their schemas under
// `components.schemas` and use the same `#/components/schemas/X` refs. So the AsyncAPI schemas are lifted
// verbatim into a models-only OpenAPI document, and the same generator produces the event DTOs. That keeps the
// toolchain JVM-only (no Node/AsyncAPI CLI) while api/asyncapi.yaml stays the single source of truth.
val asyncApiSpec = file("api/asyncapi.yaml")
val asyncApiModelsSpec = generatedDir.map { it.file("asyncapi-models/openapi.yaml") }

val extractAsyncApiSchemas =
    tasks.register("extractAsyncApiSchemas") {
        group = "contracts"
        description = "Lifts the components.schemas of api/asyncapi.yaml into a models-only OpenAPI document"
        val input = asyncApiSpec
        val output = asyncApiModelsSpec.map { it.asFile }
        inputs.file(input)
        outputs.file(output)
        doLast {
            @Suppress("UNCHECKED_CAST")
            val asyncApi = input.reader().use { Yaml().load<Map<String, Any?>>(it) }
            val info = asyncApi["info"] as Map<*, *>
            val schemas = (asyncApi["components"] as Map<*, *>)["schemas"]
            val openApi =
                linkedMapOf(
                    "openapi" to "3.0.3",
                    "info" to mapOf("title" to "${info["title"]} (event models)", "version" to info["version"]),
                    "paths" to emptyMap<String, Any>(),
                    "components" to mapOf("schemas" to schemas),
                )
            val options = DumperOptions().apply { defaultFlowStyle = DumperOptions.FlowStyle.BLOCK }
            output.get().apply { parentFile.mkdirs() }.writeText(Yaml(options).dump(openApi))
        }
    }

val generateEventModels =
    tasks.register<GenerateTask>("generateEventModels") {
        group = "contracts"
        description = "Generates the Kafka event DTOs from api/asyncapi.yaml"
        dependsOn(extractAsyncApiSchemas)
        generatorName.set("kotlin-spring")
        inputSpec.set(asyncApiModelsSpec)
        outputDir.set(generatedDir.map { it.dir("asyncapi") })
        packageName.set("$basePackage.generated.event")
        modelPackage.set("$basePackage.generated.event.model")
        globalProperties.set(mapOf("models" to "", "apis" to "false", "supportingFiles" to "false"))
        configOptions.set(commonGeneratorOptions)
    }

sourceSets {
    main {
        kotlin {
            srcDir(generatedDir.map { it.dir("openapi/src/main/kotlin") })
            srcDir(generatedDir.map { it.dir("asyncapi/src/main/kotlin") })
        }
    }
}

tasks.compileKotlin {
    dependsOn(generateRestApi, generateEventModels)
}

// Publish both contracts with the running service: GET /contracts/openapi.yaml and /contracts/asyncapi.yaml.
tasks.processResources {
    from("api") {
        include("openapi.yaml", "asyncapi.yaml")
        into("static/contracts")
    }
}

// Lint only hand-written code. The generated directories are part of the main source set, so the lint tasks still
// declare the generators as dependencies (Gradle requires it), and skip their output.
tasks.withType<org.jmailen.gradle.kotlinter.tasks.LintTask>().configureEach {
    dependsOn(generateRestApi, generateEventModels)
    exclude { it.file.path.contains("/build/generated/") }
}
tasks.withType<org.jmailen.gradle.kotlinter.tasks.FormatTask>().configureEach {
    dependsOn(generateRestApi, generateEventModels)
    exclude { it.file.path.contains("/build/generated/") }
}

// ---------------------------------------------------------------------------------------------------------------------
// Tests: `test` is fast (no Docker); `integrationTest` runs against real PostgreSQL and Kafka via Testcontainers.
// ---------------------------------------------------------------------------------------------------------------------
@Suppress("UnstableApiUsage")
testing {
    suites {
        named<JvmTestSuite>("test") {
            useJUnitJupiter()
        }

        register<JvmTestSuite>("integrationTest") {
            useJUnitJupiter()
            dependencies {
                implementation(project())
                implementation("org.springframework.boot:spring-boot-starter-test")
                implementation("org.springframework.boot:spring-boot-starter-webmvc-test")
                implementation("org.springframework.boot:spring-boot-starter-data-jpa")
                implementation("org.springframework.boot:spring-boot-starter-kafka")
                implementation("org.springframework.boot:spring-boot-testcontainers")
                implementation("org.testcontainers:testcontainers-junit-jupiter")
                implementation("org.testcontainers:testcontainers-postgresql")
                implementation("org.testcontainers:testcontainers-kafka")
                implementation("org.awaitility:awaitility-kotlin")
                implementation("com.atlassian.oai:swagger-request-validator-mockmvc:2.46.1")
                runtimeOnly("org.junit.platform:junit-platform-launcher")
            }
            targets.all {
                testTask.configure {
                    shouldRunAfter(tasks.test)
                }
            }
        }
    }
}

// Integration tests reuse the unit tests' fixtures.
sourceSets.named("integrationTest") {
    compileClasspath += sourceSets.test.get().output
    runtimeClasspath += sourceSets.test.get().output
}

configurations.named("integrationTestImplementation") {
    extendsFrom(configurations.implementation.get())
}
configurations.named("integrationTestRuntimeOnly") {
    extendsFrom(configurations.runtimeOnly.get())
}

tasks.check {
    dependsOn(testing.suites.named("integrationTest"))
}
