package nl.tjedrowald.orderlines

import org.springframework.boot.autoconfigure.SpringBootApplication
import org.springframework.boot.runApplication

@SpringBootApplication
class OrderLinesApplication

fun main(args: Array<String>) {
    runApplication<OrderLinesApplication>(*args)
}
