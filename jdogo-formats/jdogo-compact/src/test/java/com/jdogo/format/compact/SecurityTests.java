package com.jdogo.format.compact;

import com.jdogo.api.FormatMode;
import com.jdogo.api.JDogoConfig;
import com.jdogo.api.exception.JDogoDeserializationException;
import com.jdogo.api.exception.JDogoSerializationException;
import com.jdogo.api.type.TypeReference;
import com.jdogo.core.mapper.JDogoCoreMapper;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.*;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class SecurityTests {

    public record SimpleNode(String id, List<Object> children) {}
    public record UserProfile(long id, String username, String email) {}

    @Test
    @DisplayName("Payload size limit rejects oversized payloads")
    void testMaxPayloadBytesLimit() {
        JDogoConfig strictConfig = JDogoConfig.builder()
                .formatMode(FormatMode.COMPACT)
                .maxPayloadBytes(50) // only 50 bytes allowed
                .build();
        JDogoCoreMapper mapper = JDogoCoreMapper.create(strictConfig);

        // 100 character payload exceeds 50 bytes limit
        String bigPayload = "@id,username,email\n" + "1|" + "A".repeat(100) + "|test@example.com";

        assertThatThrownBy(() -> mapper.decode(bigPayload, UserProfile.class))
                .isInstanceOf(JDogoDeserializationException.class)
                .hasMessageContaining("Payload size exceeds maximum allowed bytes");
    }

    @Test
    @DisplayName("Recursion limit rejects deeply nested objects on serialization")
    void testMaxDepthSerializationLimit() {
        JDogoConfig shallowConfig = JDogoConfig.builder()
                .formatMode(FormatMode.COMPACT)
                .maxDepth(3)
                .build();
        JDogoCoreMapper mapper = JDogoCoreMapper.create(shallowConfig);

        // Build 5 levels deep
        List<Object> level5 = List.of("leaf");
        List<Object> level4 = List.of(level5);
        List<Object> level3 = List.of(level4);
        List<Object> level2 = List.of(level3);
        SimpleNode root = new SimpleNode("root", level2);

        assertThatThrownBy(() -> mapper.encode(root))
                .isInstanceOf(JDogoSerializationException.class)
                .hasMessageContaining("Maximum depth exceeded");
    }

    @Test
    @DisplayName("Recursion limit rejects deeply nested structures on deserialization")
    void testMaxDepthDeserializationLimit() {
        JDogoConfig shallowConfig = JDogoConfig.builder()
                .formatMode(FormatMode.COMPACT)
                .maxDepth(2)
                .build();
        JDogoCoreMapper mapper = JDogoCoreMapper.create(shallowConfig);

        String nestedPayload = "@id,children\nnode-1|[[[[[nested]]]]]";

        assertThatThrownBy(() -> mapper.decode(nestedPayload, SimpleNode.class))
                .isInstanceOf(JDogoDeserializationException.class)
                .hasMessageContaining("Maximum deserialization depth exceeded");
    }

    public record UserWithMeta(long id, Map<String, String> metadata) {}

    @Test
    @DisplayName("Polymorphic allowlist blocks unauthorized classes")
    void testPolymorphicAllowlist() {
        JDogoConfig restrictedConfig = JDogoConfig.builder()
                .formatMode(FormatMode.COMPACT)
                .build();

        JDogoCoreMapper mapper = JDogoCoreMapper.create(restrictedConfig);

        // org.assertj.core.api.Assertions is outside java.* and com.jdogo.*
        assertThatThrownBy(() -> mapper.decode("@name\ntest", org.assertj.core.api.Assertions.class))
                .isInstanceOf(JDogoDeserializationException.class)
                .hasMessageContaining("Target class is not permitted by polymorphic security allowlist");
    }

    @Test
    @DisplayName("Handles delimiter injection and malformed inputs gracefully")
    void testMalformedInputHandling() {
        JDogoCoreMapper mapper = JDogoCoreMapper.create();

        // Broken record / incomplete columns
        String brokenRow = "@id,username,email\n1|onlyOneValue";
        UserProfile user = mapper.decode(brokenRow, UserProfile.class);
        assertThat(user).isNotNull();
        assertThat(user.id()).isEqualTo(1L);
        assertThat(user.username()).isEqualTo("onlyOneValue");
        assertThat(user.email()).isNull();

        // Unclosed braces inside nested property
        String unclosedBrace = "@id,metadata\n1|{brokenKey=brokenVal";
        UserWithMeta record = mapper.decode(unclosedBrace, UserWithMeta.class);
        // Does not throw unhandled exception or hang in infinite loop
        assertThat(record).isNotNull();
    }

    @Test
    @DisplayName("Null, empty, and whitespace strings safely decode to null")
    void testNullAndEmptyInputs() {
        JDogoCoreMapper mapper = JDogoCoreMapper.create();

        assertThat(mapper.decode(null, UserProfile.class)).isNull();
        assertThat(mapper.decode("", UserProfile.class)).isNull();
        assertThat(mapper.decode("   \n\t  ", UserProfile.class)).isNull();
    }

    @Test
    @DisplayName("Null values encode safely")
    void testNullEncoding() {
        JDogoCoreMapper mapper = JDogoCoreMapper.create();
        String encoded = mapper.encode(null);
        assertThat(encoded).isEqualTo("null");
    }

    @Test
    @DisplayName("Collection size limit rejects oversized collections on deserialization")
    void testMaxCollectionSizeLimit() {
        JDogoConfig strictConfig = JDogoConfig.builder()
                .formatMode(FormatMode.COMPACT)
                .maxCollectionSize(5)
                .build();
        JDogoCoreMapper mapper = JDogoCoreMapper.create(strictConfig);

        StringBuilder sb = new StringBuilder("@id,username,email\n");
        for (int i = 0; i < 10; i++) {
            sb.append(i).append("|user").append(i).append("|email@test.com\n");
        }

        assertThatThrownBy(() -> mapper.decode(sb.toString(), new TypeReference<List<UserProfile>>() {}))
                .isInstanceOf(JDogoDeserializationException.class)
                .hasMessageContaining("Maximum collection size exceeded");
    }
}
