package nl.tjedrowald.orderlines

import org.junit.jupiter.api.BeforeEach
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.context.annotation.Import
import org.springframework.jdbc.core.JdbcTemplate

/** One Spring context and one pair of containers, shared by every integration test. */
@SpringBootTest
@AutoConfigureMockMvc
@Import(IntegrationTestContainers::class)
abstract class AbstractIntegrationTest {
    @Autowired
    protected lateinit var jdbcTemplate: JdbcTemplate

    @BeforeEach
    fun cleanDatabase() {
        jdbcTemplate.update("TRUNCATE order_line")
    }
}
