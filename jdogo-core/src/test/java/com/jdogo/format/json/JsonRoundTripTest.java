package com.jdogo.format.json;

import static org.junit.jupiter.api.Assertions.*;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import com.jdogo.api.FormatMode;
import com.jdogo.api.JDogoConfig;
import com.jdogo.api.JDogoMapper;
import com.jdogo.api.type.TypeReference;
import com.jdogo.core.mapper.JDogoCoreMapper;

public class JsonRoundTripTest {

    public record Item(UUID id, String name, BigDecimal price, List<String> tags) {}

    @Test
    public void testJsonRoundTrip() {
        JDogoMapper mapper = JDogoCoreMapper.create(JDogoConfig.builder().formatMode(FormatMode.JSON).build());

        UUID id = UUID.randomUUID();
        Item item = new Item(id, "Smartphone", new BigDecimal("799.99"), List.of("electronics", "mobile"));

        String json = mapper.encode(item);
        assertNotNull(json);
        assertTrue(json.contains("\"name\":\"Smartphone\""));

        Item decoded = mapper.decode(json, Item.class);
        assertNotNull(decoded);
        assertEquals(item.id(), decoded.id());
        assertEquals(item.name(), decoded.name());
        assertEquals(item.price(), decoded.price());
        assertEquals(item.tags(), decoded.tags());
    }

    @Test
    public void testJsonListRoundTrip() {
        JDogoMapper mapper = JDogoCoreMapper.create(JDogoConfig.builder().formatMode(FormatMode.JSON).build());

        Item item1 = new Item(UUID.randomUUID(), "Item 1", BigDecimal.TEN, List.of("t1"));
        Item item2 = new Item(UUID.randomUUID(), "Item 2", BigDecimal.ONE, List.of("t2"));

        List<Item> list = List.of(item1, item2);
        String json = mapper.encode(list);
        assertTrue(json.startsWith("["));

        List<Item> decoded = mapper.decode(json, new TypeReference<List<Item>>() {});
        assertEquals(2, decoded.size());
        assertEquals("Item 1", decoded.get(0).name());
        assertEquals("Item 2", decoded.get(1).name());
    }
}
