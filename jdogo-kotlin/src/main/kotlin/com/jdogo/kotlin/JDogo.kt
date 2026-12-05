package com.jdogo.kotlin

import com.jdogo.JDogo

/**
 * Writes this value as JDogo text ([JDogo.encode]) with named options:
 * `rows.toJDogo()`, `rows.toJDogo(mode = JDogo.Mode.READABLE)`, `rows.toJDogo(timeDeltas = true)`.
 */
public fun Any?.toJDogo(mode: JDogo.Mode = JDogo.Mode.COMPACT, timeDeltas: Boolean = false): String =
    JDogo.encode(this, JDogo.EncodeOptions(mode, timeDeltas))

/**
 * Reads JDogo text (or JSON) back to maps, lists and scalars ([JDogo.decode]). To read into your own classes,
 * use `JDogoMapper.decode<T>(text)`.
 */
public fun String.decodeJDogo(): Any? = JDogo.decode(this)
