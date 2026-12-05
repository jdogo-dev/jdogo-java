package com.jdogo.kotlin

import com.jdogo.JDogo
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import kotlin.coroutines.Continuation
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.coroutines.startCoroutine

/** Runs a suspend block that completes without real suspension (as in these tests), without a coroutines library. */
private fun <T> runSuspend(block: suspend () -> T): T {
    var result: Result<T>? = null
    block.startCoroutine(Continuation(EmptyCoroutineContext) { result = it })
    return result!!.getOrThrow()
}

internal class JDogoKotlinApiTest {

    private val rows = (0 until 30).map { mapOf("id" to it, "city" to "Berlin") }

    @Test
    fun encodeAndDecode() {
        val text = rows.toJDogo()
        assertThat(text).isEqualTo(JDogo.encode(rows))
        assertThat(text.decodeJDogo<Any?>()).isEqualTo(rows)
        assertThat(rows.toJDogo(mode = JDogo.Mode.READABLE).decodeJDogo<Any?>()).isEqualTo(rows)
    }

    @Test
    fun optimizeAndReceipts() {
        var seen: String? = null
        onReceipt { seen = it.chosen() }.use {
            val (text, receipt) = optimize(rows, tokenBudget = 10)
            assertThat(text.decodeJDogo<Any?>()).isEqualTo(rows)
            assertThat(receipt.overBudget()).isTrue()
        }
        assertThat(seen).isEqualTo("jdogo")
    }

    @Test
    fun askSuspends() {
        val prompts = mutableListOf<String>()
        val res = runSuspend { ask("How many rows are there?", rows.take(4)) { p -> prompts.add(p); "count" } }
        assertThat((res.answer() as Number).toDouble()).isEqualTo(4.0)
        assertThat(prompts).hasSize(1)
    }

    @Test
    fun askFallsBackToTheRowsInTwoSteps() {
        val replies = ArrayDeque(listOf("NEED_ROWS", "four"))
        val res = runSuspend { ask("Describe the rows", rows.take(4)) { replies.removeFirst() } }
        assertThat(res.route()).isEqualTo("rows")
        assertThat(res.answer()).isEqualTo("four")
        assertThat(res.fallbackUsed()).isTrue()
    }

    @Test
    fun askBlockingIsTheSame() {
        val res = askBlocking("How many rows are there?", rows.take(4)) { "count" }
        assertThat((res.answer() as Number).toDouble()).isEqualTo(4.0)
    }

    @Test
    fun reifiedDecode() {
        val users = listOf(User(1, "Ana", true), User(2, "Bo", false))
        val text = users.toJDogo()
        assertThat(text.decodeJDogo<List<User>>()).isEqualTo(users)
        assertThat(users[0].toJDogo().decodeJDogo<User>()).isEqualTo(users[0])
        assertThat(text.toByteArray().decodeJDogo<List<User>>()).isEqualTo(users)
        assertThat(text.decodeJDogo<Any?>()).isInstanceOf(List::class.java)
    }
}
