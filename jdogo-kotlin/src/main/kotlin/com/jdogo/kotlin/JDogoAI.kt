package com.jdogo.kotlin

import com.jdogo.ai.JDogoAI
import com.jdogo.ai.OptimizeOptions
import com.jdogo.ai.OptimizeResult
import com.jdogo.ai.Receipt
import com.jdogo.ai.tokenizer.EncodingType
import com.jdogo.api.FormatMode

// Needs dev.jdogo:jdogo-ai on the classpath (an optional dependency of jdogo-kotlin).

/**
 * The cheaper of JDogo and JSON for a prompt, with a receipt ([JDogoAI.optimize]):
 * `val (text, receipt) = optimize(rows, tokenBudget = 4_000)`.
 */
public fun optimize(
    data: Any?,
    formats: List<FormatMode> = listOf(FormatMode.COMPACT, FormatMode.JSON),
    encoding: EncodingType = EncodingType.O200K_BASE,
    tokenBudget: Int = -1,
): OptimizeResult = JDogoAI.optimize(data, OptimizeOptions(formats, encoding, tokenBudget))

/**
 * Answers [question] over [rows]: the model writes an expression, JDogo computes the answer over every row and
 * checks it ([JDogoAI.ask]). [llm] takes a prompt and returns the model's reply; it can suspend, so it can call
 * an async client directly. No coroutines library is needed: the steps run through [JDogoAI.AskFlow].
 *
 * ```
 * val res = ask("How many orders are pending?", orders) { prompt -> client.complete(prompt) }
 * ```
 */
public suspend fun ask(
    question: String,
    rows: Any?,
    fallback: Boolean = true,
    groupBy: Boolean = false,
    llm: suspend (String) -> Any?,
): JDogoAI.AskResult {
    val flow = JDogoAI.AskFlow.start(question, rows, JDogoAI.AskOptions(fallback, groupBy))
    while (!flow.done()) flow.reply(llm(flow.prompt()!!))
    return flow.result()
}

/** [ask] for code that is not in a coroutine: [llm] is a plain blocking function. */
public fun askBlocking(
    question: String,
    rows: Any?,
    fallback: Boolean = true,
    groupBy: Boolean = false,
    llm: (String) -> Any?,
): JDogoAI.AskResult = JDogoAI.ask(question, rows, { prompt -> llm(prompt) }, JDogoAI.AskOptions(fallback, groupBy))

/** Calls [listener] after every optimize; close the returned handle to stop ([JDogoAI.onReceipt]). */
public fun onReceipt(listener: (Receipt) -> Unit): AutoCloseable = JDogoAI.onReceipt { listener(it) }

/** `val (text, receipt) = optimize(rows)` */
public operator fun OptimizeResult.component1(): String = text()

public operator fun OptimizeResult.component2(): Receipt = receipt()
