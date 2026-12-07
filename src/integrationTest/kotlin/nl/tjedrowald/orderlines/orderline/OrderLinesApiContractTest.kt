package nl.tjedrowald.orderlines.orderline

import com.atlassian.oai.validator.mockmvc.OpenApiValidationMatchers.openApi
import nl.tjedrowald.orderlines.AbstractIntegrationTest
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.http.MediaType
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.get
import org.springframework.test.web.servlet.put

/**
 * The running service, checked against its own published contract: every request and response below is validated
 * against api/openapi.yaml, so the implementation and the spec cannot drift apart unnoticed.
 */
class OrderLinesApiContractTest : AbstractIntegrationTest() {
    @Autowired
    private lateinit var mockMvc: MockMvc

    private val contract = openApi().isValid("api/openapi.yaml")

    @Test
    fun `replace then read conforms to the contract`() {
        mockMvc
            .put("/orders/ORD-CONTRACT-1/lines") {
                contentType = MediaType.APPLICATION_JSON
                content =
                    """
                    { "lines": [
                        { "lineNo": 1, "sku": "SKU-CABLE", "quantity": 2, "unitPrice": { "value": 24900, "currency": "EUR" } },
                        { "lineNo": 2, "sku": "SKU-WALLBOX", "quantity": 1, "unitPrice": { "value": 89900, "currency": "EUR" } }
                    ] }
                    """
            }.andExpect {
                status { isNoContent() }
                match(contract)
            }

        mockMvc.get("/orders/ORD-CONTRACT-1/lines").andExpect {
            status { isOk() }
            jsonPath("$.totals[0].value") { value(139_700) }
            match(contract)
        }
    }

    @Test
    fun `not found conforms to the contract`() {
        mockMvc.get("/orders/ORD-UNKNOWN/lines").andExpect {
            status { isNotFound() }
            match(contract)
        }
    }

    @Test
    fun `bad request conforms to the contract`() {
        mockMvc
            .put("/orders/ORD-CONTRACT-2/lines") {
                contentType = MediaType.APPLICATION_JSON
                content = """{ "lines": [ { "lineNo": 1, "sku": "SKU-CABLE", "quantity": 1, "unitPrice": { "value": 100, "currency": "XYZ" } } ] }"""
            }.andExpect {
                status { isBadRequest() }
                match(contract)
            }
    }
}
