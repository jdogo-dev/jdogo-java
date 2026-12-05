package com.jdogo.kotlin

import com.jdogo.JDogo
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test

// Plain data classes: no @JvmRecord, no var, no no-arg constructor.
internal data class User(val id: Long, val name: String, val active: Boolean)
internal data class Line(val sku: String, val qty: Int)
internal data class Order(val id: Long, val lines: List<Line>, val note: String?)
internal data class Settings(val name: String, val retries: Int = 3, val tags: List<String> = listOf("default"))

internal class DataClassBindingTest {

    @Test
    fun plainDataClass() {
        val user = User(1, "Ana", true)
        assertThat(JDogo.decode(JDogo.encode(user), User::class.java)).isEqualTo(user)
    }

    @Test
    fun listOfDataClasses() {
        val users = listOf(User(1, "Ana", true), User(2, "Bo", false))
        assertThat(JDogo.decodeList(JDogo.encode(users), User::class.java)).isEqualTo(users)
    }

    @Test
    fun nestedAndNullable() {
        val order = Order(7, listOf(Line("A-1", 2), Line("B-7", 1)), null)
        assertThat(JDogo.decode(JDogo.encode(order), Order::class.java)).isEqualTo(order)
    }

    @Test
    fun missingKeysTakeTheKotlinDefaults() {
        assertThat(JDogo.decode("{name:x}", Settings::class.java)).isEqualTo(Settings("x"))
        assertThat(JDogo.decode("{name:x,retries:5}", Settings::class.java)).isEqualTo(Settings("x", 5))
    }

    @Test
    fun aMissingRequiredValueIsReportedByName() {
        assertThatThrownBy { JDogo.decode("{id:1,active:true}", User::class.java) }
            .hasMessageContaining("name")
    }
}
