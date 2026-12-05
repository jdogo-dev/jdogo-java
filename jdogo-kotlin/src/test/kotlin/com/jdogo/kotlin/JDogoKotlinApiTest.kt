package com.jdogo.kotlin

import com.jdogo.JDogo
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test

internal class JDogoKotlinApiTest {

    private val rows = (0 until 30).map { mapOf("id" to it, "city" to "Berlin") }

    @Test
    fun encodeAndDecode() {
        val text = rows.toJDogo()
        assertThat(text).isEqualTo(JDogo.encode(rows))
        assertThat(text.decodeJDogo()).isEqualTo(rows)
        assertThat(rows.toJDogo(mode = JDogo.Mode.READABLE).decodeJDogo()).isEqualTo(rows)
    }

    @Test
    fun optimizeAndReceipts() {
        var seen: String? = null
        onReceipt { seen = it.chosen() }.use {
            val (text, receipt) = optimize(rows, tokenBudget = 10)
            assertThat(text.decodeJDogo()).isEqualTo(rows)
            assertThat(receipt.overBudget()).isTrue()
        }
        assertThat(seen).isEqualTo("jdogo")
    }

    @Test
    fun askWithALambda() {
        val res = ask("How many rows are there?", rows.take(4)) { "count" }
        assertThat((res.answer() as Number).toDouble()).isEqualTo(4.0)
    }
}
