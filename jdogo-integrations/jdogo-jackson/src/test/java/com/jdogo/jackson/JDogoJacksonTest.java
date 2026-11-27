package com.jdogo.jackson;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.jdogo.api.FormatMode;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class JDogoJacksonTest {

    private ObjectMapper objectMapper;
    private JDogoTreeCodec codec;

    @BeforeEach
    void setUp() {
        objectMapper = new ObjectMapper();
        objectMapper.registerModule(new JDogoJacksonModule());
        codec = new JDogoTreeCodec(objectMapper);
    }

    private JsonNode json(String text) throws Exception {
        return objectMapper.readTree(text);
    }

    @Test
    @DisplayName("A table round-trips and is written as a 2.x document")
    void testArrayNodeToJDogoRoundTrip() throws Exception {
        JsonNode array = json("[{\"id\":101,\"name\":\"Alice\",\"active\":true},{\"id\":102,\"name\":\"Bob\",\"active\":false}]");

        String wire = codec.toJDogo(array);
        assertThat(wire).isEqualTo("@id,name,active\n101,Alice,true\n102,Bob,false");
        assertThat(codec.fromJDogo(wire)).isEqualTo(array);
    }

    @Test
    @DisplayName("A single object round-trips")
    void testSingleObjectNodeRoundTrip() throws Exception {
        JsonNode obj = json("{\"sku\":\"ITEM-99\",\"price\":49.99}");
        JsonNode restored = codec.fromJDogo(codec.toJDogo(obj));
        assertThat(restored).isEqualTo(obj);
    }

    @Test
    @DisplayName("Nested values, number-like strings, nulls and one-row tables survive")
    void testLossless() throws Exception {
        for (String text : new String[] {
                "[{\"id\":1,\"zip\":\"007\",\"tags\":[\"a\",\"b\"],\"user\":{\"name\":\"Ana\",\"x\":null}}]",
                "[{\"a\":1},{\"b\":2}]",
                "[]", "{}", "[1,\"2\",true,null]", "\"plain\"", "42",
                "{\"text\":\"commas, | pipes ; and \\\"quotes\\\"\"}" }) {
            JsonNode node = json(text);
            assertThat(codec.fromJDogo(codec.toJDogo(node))).as(text).isEqualTo(node);
            assertThat(codec.fromJDogo(codec.toJDogo(node, FormatMode.TYPED))).as("typed " + text).isEqualTo(node);
        }
        assertThat(codec.fromJDogo(codec.toJDogo(objectMapper.nullNode())).isNull()).isTrue();
    }

    @Test
    @DisplayName("Plain JSON is accepted as input")
    void testReadsJson() throws Exception {
        assertThat(codec.fromJDogo("{\"a\":[1,2]}")).isEqualTo(json("{\"a\":[1,2]}"));
    }
}
