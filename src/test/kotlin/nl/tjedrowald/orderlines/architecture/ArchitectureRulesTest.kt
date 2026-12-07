package nl.tjedrowald.orderlines.architecture

import com.tngtech.archunit.base.DescribedPredicate
import com.tngtech.archunit.core.domain.JavaConstructorCall
import com.tngtech.archunit.core.importer.ImportOption
import com.tngtech.archunit.junit.AnalyzeClasses
import com.tngtech.archunit.junit.ArchTest
import com.tngtech.archunit.lang.ArchRule
import com.tngtech.archunit.lang.syntax.ArchRuleDefinition.classes
import com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses
import com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noFields
import com.tngtech.archunit.library.Architectures.layeredArchitecture
import com.tngtech.archunit.library.GeneralCodingRules
import com.tngtech.archunit.library.dependencies.SlicesRuleDefinition.slices
import nl.tjedrowald.orderlines.orderline.adapter.outbound.database.OrderLineDatabaseAdapter
import nl.tjedrowald.orderlines.orderline.port.outbound.OrderLineLock
import org.springframework.beans.factory.annotation.Autowired

/**
 * The hexagon, enforced. A rule that is only written down in a README erodes with the first deadline. These
 * fail the build instead.
 *
 * Only production code is analysed ([ImportOption.DoNotIncludeTests]): tests legitimately reach across layers
 * for setup and assertions. [ArchitectureRulesHaveTeethTest] proves that the key rules do fail on a violation,
 * so none of them passes by matching nothing.
 */
@AnalyzeClasses(packages = ["$BASE_PACKAGE"], importOptions = [ImportOption.DoNotIncludeTests::class])
class ArchitectureRulesTest {
    /**
     * Dependencies point inwards. Adapters reach the core only through ports, never through the application
     * service, and never through each other. Spring wires the service in as the port implementation.
     */
    @ArchTest
    val hexagonalLayers: ArchRule =
        layeredArchitecture()
            .consideringOnlyDependenciesInLayers()
            .layer(DOMAIN).definedBy("..orderline.domain..")
            .layer(PORTS).definedBy("..orderline.port..")
            .layer(APPLICATION).definedBy("..orderline.application..")
            .layer(INBOUND_ADAPTERS).definedBy("..orderline.adapter.inbound..")
            .layer(OUTBOUND_ADAPTERS).definedBy("..orderline.adapter.outbound..")
            .whereLayer(INBOUND_ADAPTERS).mayNotBeAccessedByAnyLayer()
            .whereLayer(OUTBOUND_ADAPTERS).mayNotBeAccessedByAnyLayer()
            .whereLayer(APPLICATION).mayNotBeAccessedByAnyLayer()
            .whereLayer(PORTS).mayOnlyBeAccessedByLayers(APPLICATION, INBOUND_ADAPTERS, OUTBOUND_ADAPTERS)
            .whereLayer(DOMAIN).mayOnlyBeAccessedByLayers(PORTS, APPLICATION, INBOUND_ADAPTERS, OUTBOUND_ADAPTERS)

    /** The domain is plain Kotlin: no Spring, JPA, Jackson, Kafka or generated contract type. An allowlist, not a denylist. */
    @ArchTest
    val domainIsFrameworkFree: ArchRule =
        classes()
            .that().resideInAPackage("..domain..")
            .should().onlyDependOnClassesThat().resideInAnyPackage("..domain..", *LANGUAGE_PACKAGES)
            .because("the domain must be testable and understandable without any framework")

    /** A port signature is the core's contract, so it may only speak domain types. */
    @ArchTest
    val portsSpeakDomainTypesOnly: ArchRule =
        classes()
            .that().resideInAPackage("..port..")
            .should().onlyDependOnClassesThat().resideInAnyPackage("..domain..", "..port..", *LANGUAGE_PACKAGES)
            .because("ports must not leak JPA entities, Spring Data types or generated DTOs")

    /**
     * The application layer orchestrates ports. Spring's stereotype and transaction annotations are the only
     * framework types it may touch: no repository, Kafka template, JSON mapper or meter registry.
     */
    @ArchTest
    val applicationDependsOnPortsNotInfrastructure: ArchRule =
        classes()
            .that().resideInAPackage("..application..")
            .should().onlyDependOnClassesThat().resideInAnyPackage(
                "..domain..",
                "..port..",
                "..application..",
                "org.springframework.stereotype..",
                "org.springframework.transaction.annotation..",
                *LANGUAGE_PACKAGES,
            )

    @ArchTest
    val adaptersDoNotDependOnEachOther: ArchRule =
        slices().matching("..orderline.adapter.(*).(*)..").should().notDependOnEachOther()

    /** The DTOs generated from api/openapi.yaml belong to the REST adapter and are mapped there. */
    @ArchTest
    val restContractTypesStayInTheRestAdapter: ArchRule =
        noClasses()
            .that().resideOutsideOfPackages("..adapter.inbound.rest..", "..generated.rest..")
            .should().dependOnClassesThat().resideInAPackage("..generated.rest..")

    /** The DTOs generated from api/asyncapi.yaml belong to the Kafka adapter and are mapped there. */
    @ArchTest
    val eventContractTypesStayInTheKafkaAdapter: ArchRule =
        noClasses()
            .that().resideOutsideOfPackages("..adapter.inbound.kafka..", "..generated.event..")
            .should().dependOnClassesThat().resideInAPackage("..generated.event..")

    @ArchTest
    val persistenceStaysInTheDatabaseAdapter: ArchRule =
        noClasses()
            .that().resideOutsideOfPackage("..adapter.outbound.database..")
            .should().dependOnClassesThat().resideInAnyPackage("jakarta.persistence..", "org.springframework.data..", "org.hibernate..")

    @ArchTest
    val kafkaStaysInMessagingCode: ArchRule =
        noClasses()
            .that().resideOutsideOfPackages("..adapter.inbound.kafka..", "..shared.messaging..")
            .should().dependOnClassesThat().resideInAnyPackage("org.apache.kafka..", "org.springframework.kafka..")

    /**
     * An [OrderLineLock] proves that the transaction holds the advisory lock, so only the adapter that takes the
     * lock may create one. The constructor is `internal`, which Kotlin cannot narrow further, so this rule
     * closes the gap. Without it, any class in the module could forge a token and skip the lock.
     */
    @ArchTest
    val onlyTheDatabaseAdapterCreatesOrderLineLocks: ArchRule =
        noClasses()
            .that().doNotBelongToAnyOf(OrderLineDatabaseAdapter::class.java, OrderLineLock::class.java)
            .should().callConstructorWhere(constructorOf(OrderLineLock::class.java))
            .because("an OrderLineLock must only come from withOrderLinesLock, which takes the advisory lock")

    @ArchTest
    val noFieldInjection: ArchRule =
        noFields().should().beAnnotatedWith(Autowired::class.java).because("use constructor injection")

    @ArchTest
    val noStandardStreams: ArchRule = GeneralCodingRules.NO_CLASSES_SHOULD_ACCESS_STANDARD_STREAMS

    @ArchTest
    val topLevelPackagesAreFreeOfCycles: ArchRule = slices().matching("$BASE_PACKAGE.(*)..").should().beFreeOfCycles()

    private companion object {
        const val DOMAIN = "Domain"
        const val PORTS = "Ports"
        const val APPLICATION = "Application"
        const val INBOUND_ADAPTERS = "Inbound adapters"
        const val OUTBOUND_ADAPTERS = "Outbound adapters"

        /** What compiled Kotlin itself depends on (stdlib, nullability annotations) plus the JDK. */
        val LANGUAGE_PACKAGES = arrayOf("java..", "kotlin..", "org.jetbrains.annotations..")

        fun constructorOf(type: Class<*>): DescribedPredicate<JavaConstructorCall> = DescribedPredicate.describe("a constructor of ${type.simpleName}") { it.targetOwner.isEquivalentTo(type) }
    }
}

const val BASE_PACKAGE = "nl.tjedrowald.orderlines"
