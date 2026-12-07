package nl.tjedrowald.orderlines.shared.messaging

import jakarta.validation.ConstraintViolationException
import jakarta.validation.Validator
import org.springframework.stereotype.Component
import tools.jackson.databind.json.JsonMapper

/**
 * The single choke point every incoming event passes through. It deserializes the payload into the DTO
 * generated from the AsyncAPI contract and validates it against the constraints generated onto that DTO
 * (`required`, `pattern`, `minimum`, ...). The published schema is enforced without hand-written checks.
 *
 * @throws tools.jackson.core.JacksonException when the payload is not valid JSON or misses a required field.
 * @throws ConstraintViolationException when the payload violates the schema, naming every violated path.
 */
@Component
class ValidatingEventDeserializer(
    private val jsonMapper: JsonMapper,
    private val validator: Validator,
) {
    fun <T : Any> deserialize(
        payload: String,
        type: Class<T>,
    ): T {
        val event = jsonMapper.readValue(payload, type)
        val violations = validator.validate(event)
        if (violations.isNotEmpty()) {
            val details = violations.map { "${it.propertyPath} ${it.message}" }.sorted()
            throw ConstraintViolationException("${type.simpleName} violates its contract: $details", violations)
        }
        return event
    }
}
