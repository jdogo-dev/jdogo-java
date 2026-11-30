package com.jdogo.kotlin

import com.jdogo.api.FormatMode
import com.jdogo.api.JDogoConfig
import com.jdogo.core.mapper.JDogoCoreMapper
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test

@JvmRecord
internal data class KotlinUser(
    val id: Long,
    val username: String,
    val active: Boolean
)

internal class JDogoKotlinTest {

    private val mapper = JDogoCoreMapper.create(
        JDogoConfig.builder().formatMode(FormatMode.COMPACT).build()
    )

    @Test
    @DisplayName("Decodes single object using reified Kotlin decode extension")
    fun testReifiedSingleDecode() {
        val payload = "@id,username,active\n42|alex_k|true"
        val user: KotlinUser = mapper.decode(payload)

        assertThat(user.id).isEqualTo(42L)
        assertThat(user.username).isEqualTo("alex_k")
        assertThat(user.active).isTrue()
    }

    @Test
    @DisplayName("Decodes collection using reified Kotlin decodeList extension")
    fun testReifiedListDecode() {
        val payload = """
            @id,username,active
            1|alice|true
            2|bob|false
        """.trimIndent()

        val list: List<KotlinUser> = mapper.decodeList(payload)

        assertThat(list).hasSize(2)
        assertThat(list[0].username).isEqualTo("alice")
        assertThat(list[1].username).isEqualTo("bob")
        assertThat(list[1].active).isFalse()
    }

    @Test
    @DisplayName("Round-trips Kotlin @JvmRecord data class seamlessly")
    fun testKotlinDataClassRoundTrip() {
        val original = KotlinUser(100L, "kotlin_dev", true)
        val encoded = mapper.encode(original)

        // The 2.x document every SDK reads; jdogo.dumps writes the same text in Python
        assertThat(encoded).isEqualTo("{id:100,username:kotlin_dev,active:true}")

        val decoded: KotlinUser = mapper.decode(encoded)
        assertThat(decoded).isEqualTo(original)
    }
}
