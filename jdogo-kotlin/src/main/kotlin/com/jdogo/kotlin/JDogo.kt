package com.jdogo.kotlin

import com.jdogo.JDogo
import kotlin.reflect.KClass
import kotlin.reflect.KType
import kotlin.reflect.typeOf

/**
 * Writes this value as JDogo text ([JDogo.encode]) with named options:
 * `rows.toJDogo()`, `rows.toJDogo(mode = JDogo.Mode.READABLE)`, `rows.toJDogo(timeDeltas = true)`.
 */
public fun Any?.toJDogo(mode: JDogo.Mode = JDogo.Mode.COMPACT, timeDeltas: Boolean = false): String =
    JDogo.encode(this, JDogo.EncodeOptions(mode, timeDeltas))

/**
 * Reads JDogo text (or JSON) into [T]: a data class (plain, `@JvmRecord` or with defaults), a list of them,
 * or `Any?` for maps, lists and scalars.
 *
 * ```
 * val user = text.decodeJDogo<User>()
 * val users = text.decodeJDogo<List<User>>()
 * val tree = text.decodeJDogo<Any?>()
 * ```
 */
public inline fun <reified T> String.decodeJDogo(): T = decodeJDogoAs(this, typeOf<T>()) as T

/** [decodeJDogo] for UTF-8 bytes. */
public inline fun <reified T> ByteArray.decodeJDogo(): T = decodeJDogoAs(String(this, Charsets.UTF_8), typeOf<T>()) as T

@PublishedApi
internal fun decodeJDogoAs(text: String, type: KType): Any? {
    val c = type.classifier as? KClass<*> ?: return JDogo.decode(text)
    return when (c) {
        Any::class, Map::class -> JDogo.decode(text)
        List::class, Collection::class, Iterable::class -> {
            val element = type.arguments.firstOrNull()?.type?.classifier as? KClass<*>
            if (element == null || element == Any::class || element == Map::class) JDogo.decode(text)
            else JDogo.decodeList(text, element.java)
        }
        else -> JDogo.decode(text, c.java)
    }
}
