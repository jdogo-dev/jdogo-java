package com.jdogo.format.toon;

import static org.junit.jupiter.api.Assertions.*;

import java.util.List;

import org.junit.jupiter.api.Test;

import com.jdogo.api.FormatMode;
import com.jdogo.api.JDogoConfig;
import com.jdogo.api.JDogoMapper;
import com.jdogo.api.type.TypeReference;
import com.jdogo.core.mapper.JDogoCoreMapper;

public class ToonRoundTripTest {

    public record Device(String serial, String model, int battery) {}

    @Test
    public void testToonSingleObjectRoundTrip() {
        JDogoMapper mapper = JDogoCoreMapper.create(JDogoConfig.builder().formatMode(FormatMode.TOON).build());

        Device dev = new Device("SN-9988", "Pixel 9", 95);
        String toon = mapper.encode(dev);
        assertNotNull(toon);
        assertTrue(toon.contains("serial: SN-9988"));
        assertTrue(toon.contains("battery: 95"));

        Device decoded = mapper.decode(toon, Device.class);
        assertNotNull(decoded);
        assertEquals(dev.serial(), decoded.serial());
        assertEquals(dev.model(), decoded.model());
        assertEquals(dev.battery(), decoded.battery());
    }

    @Test
    public void testToonTabularListRoundTrip() {
        JDogoMapper mapper = JDogoCoreMapper.create(JDogoConfig.builder().formatMode(FormatMode.TOON).build());

        Device d1 = new Device("SN-1", "Model A", 100);
        Device d2 = new Device("SN-2", "Model B", 85);
        List<Device> list = List.of(d1, d2);

        String toon = mapper.encode(list);
        assertNotNull(toon);
        assertTrue(toon.startsWith("[2]{serial,model,battery}:"));

        List<Device> decoded = mapper.decode(toon, new TypeReference<List<Device>>() {});
        assertNotNull(decoded);
        assertEquals(2, decoded.size());
        assertEquals("SN-1", decoded.get(0).serial());
        assertEquals("SN-2", decoded.get(1).serial());
        assertEquals(100, decoded.get(0).battery());
        assertEquals(85, decoded.get(1).battery());
    }
}
