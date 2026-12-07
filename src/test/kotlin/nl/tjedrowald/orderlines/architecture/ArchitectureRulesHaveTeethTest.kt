package nl.tjedrowald.orderlines.architecture

import com.tngtech.archunit.core.importer.ClassFileImporter
import nl.tjedrowald.orderlines.architecture.fixture.LockForger
import nl.tjedrowald.orderlines.architecture.fixture.domain.SpringAwareDomainType
import nl.tjedrowald.orderlines.orderline.port.outbound.OrderLineLock
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test

/**
 * An architecture rule that matches nothing passes forever. These tests feed deliberately violating fixtures
 * (test code, so they never reach production) to the real rules and expect them to fail.
 */
class ArchitectureRulesHaveTeethTest {
    private val rules = ArchitectureRulesTest()
    private val importer = ClassFileImporter()

    @Test
    fun `GIVEN a class forging an OrderLineLock WHEN checked THEN the lock rule fails`() {
        val classes = importer.importClasses(LockForger::class.java, OrderLineLock::class.java)

        assertThatThrownBy { rules.onlyTheDatabaseAdapterCreatesOrderLineLocks.check(classes) }
            .isInstanceOf(AssertionError::class.java)
            .hasMessageContaining(LockForger::class.java.name)
    }

    @Test
    fun `GIVEN a domain type depending on Spring WHEN checked THEN the framework-free rule fails`() {
        val classes = importer.importClasses(SpringAwareDomainType::class.java)

        assertThatThrownBy { rules.domainIsFrameworkFree.check(classes) }
            .isInstanceOf(AssertionError::class.java)
            .hasMessageContaining("org.springframework.stereotype.Component")
    }
}
