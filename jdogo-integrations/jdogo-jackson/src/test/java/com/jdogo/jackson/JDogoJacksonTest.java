package com.jdogo.jackson;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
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

    @Test
    @DisplayName("Converts Jackson ArrayNode to JDogo Compact tabular format and back")
    void testArrayNodeToJDogoRoundTrip() throws Exception {
        ArrayNode array = objectMapper.createArrayNode();

        ObjectNode row1 = objectMapper.createObjectNode();
        row1.put("id", 101);
        row1.put("name", "Alice");
        row1.put("active", true);

        ObjectNode row2 = objectMapper.createObjectNode();
        row2.put("id", 102);
        row2.put("name", "Bob");
        row2.put("active", false);

        array.add(row1);
        array.add(row2);

        // Convert to JDogo
        String jdogoWire = codec.toJDogo(array);
        assertThat(jdogoWire).contains("@id,name,active");
        assertThat(jdogoWire).contains("101|Alice|true");
        assertThat(jdogoWire).contains("102|Bob|false");

        // Convert back to JsonNode
        JsonNode restored = codec.fromJDogo(jdogoWire);
        assertThat(restored.isArray()).isTrue();
        assertThat(restored.size()).isEqualTo(2);

        assertThat(restored.get(0).get("id").asInt()).isEqualTo(101);
        assertThat(restored.get(0).get("name").asText()).isEqualTo("Alice");
        assertThat(restored.get(0).get("active").asBoolean()).isTrue();

        assertThat(restored.get(1).get("id").asInt()).isEqualTo(102);
        assertThat(restored.get(1).get("name").asText()).isEqualTo("Bob");
        assertThat(restored.get(1).get("active").asBoolean()).isFalse();
    }

    @Test
    @DisplayName("Converts single ObjectNode to JDogo Compact and back")
    void testSingleObjectNodeRoundTrip() throws Exception {
        ObjectNode obj = objectMapper.createObjectNode();
        obj.put("sku", "ITEM-99");
        obj.put("price", 49.99);

        String wire = codec.toJDogo(obj);
        assertThat(wire).startsWith("@sku,price\nITEM-99|49.99");

        JsonNode restored = codec.fromJDogo(wire);
        assertThat(restored.isObject()).isTrue();
        assertThat(restored.get("sku").asText()).isEqualTo("ITEM-99");
        assertThat(restored.get("price").asDouble()).isEqualTo(49.99);
    }
}
