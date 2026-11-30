package com.jdogo.kotlin

import com.jdogo.api.JDogoMapper
import com.jdogo.api.type.TypeReference
import java.io.InputStream
import java.io.Reader
import java.lang.reflect.ParameterizedType
import java.lang.reflect.Type

/**
 * Custom TypeReference that carries an explicitly constructed runtime Type.
 */
@PublishedApi
internal class ExplicitTypeReference<T>(private val explicitType: Type) : TypeReference<T>() {
    override fun getType(): Type = explicitType
}

@PublishedApi
internal class SimpleParameterizedType(
    private val rawType: Class<*>,
    private val typeArguments: Array<Type>
) : ParameterizedType {
    override fun getActualTypeArguments(): Array<Type> = typeArguments
    override fun getRawType(): Type = rawType
    override fun getOwnerType(): Type? = null
}

/**
 * Decodes a JDogo wire payload string into a reified target type [T].
 *
 * Example:
 * ```kotlin
 * val user: UserProfile = mapper.decode(payload)
 * ```
 */
public inline fun <reified T : Any> JDogoMapper.decode(text: String): T {
    return this.decode(text, T::class.java)
}

/**
 * Reads and decodes a stream Reader into a reified target type [T].
 */
public inline fun <reified T : Any> JDogoMapper.read(reader: Reader): T {
    return this.read(reader, T::class.java)
}

/**
 * Reads and decodes an InputStream into a reified target type [T].
 */
public inline fun <reified T : Any> JDogoMapper.read(input: InputStream): T {
    return this.read(input, T::class.java)
}

/**
 * Decodes a JDogo tabular wire payload into a typed List of [T].
 *
 * Example:
 * ```kotlin
 * val catalog: List<Product> = mapper.decodeList(payload)
 * ```
 */
public inline fun <reified T : Any> JDogoMapper.decodeList(text: String): List<T> {
    val listType = SimpleParameterizedType(List::class.java, arrayOf(T::class.java))
    val typeRef = ExplicitTypeReference<List<T>>(listType)
    return this.decode(text, typeRef)
}
