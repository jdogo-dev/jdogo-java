package com.jdogo.spring.boot;

import static org.junit.jupiter.api.Assertions.*;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;

import org.junit.jupiter.api.Test;

import com.jdogo.api.FormatMode;
import com.jdogo.api.JDogoMapper;

public class JDogoSpringBootStarterTest {

    public record MessagePayload(String text, int code) {}

    @Test
    public void testAutoConfigurationAndConverter() throws Exception {
        JDogoProperties properties = new JDogoProperties();
        properties.setFormatMode(FormatMode.COMPACT);

        JDogoAutoConfiguration autoConfig = new JDogoAutoConfiguration(properties);
        JDogoMapper mapper = autoConfig.jdogoMapper();
        assertNotNull(mapper);

        JDogoHttpMessageConverter converter = autoConfig.jdogoHttpMessageConverter(mapper);
        assertTrue(converter.canWrite(MessagePayload.class, JDogoHttpMessageConverter.MEDIA_TYPE_COMPACT));
        assertTrue(converter.canRead(MessagePayload.class, JDogoHttpMessageConverter.MEDIA_TYPE_COMPACT));

        MessagePayload original = new MessagePayload("Spring Boot JDogo", 200);
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        converter.write(original, JDogoHttpMessageConverter.MEDIA_TYPE_COMPACT, out);

        byte[] bytes = out.toByteArray();
        assertTrue(bytes.length > 0);

        MessagePayload readBack = converter.read(MessagePayload.class, new ByteArrayInputStream(bytes));
        assertNotNull(readBack);
        assertEquals("Spring Boot JDogo", readBack.text());
        assertEquals(200, readBack.code());
    }

    public record Reading(int k, String ts) {}

    @Test
    public void timeDeltasWritesTimeColumnsForCompactOnly() throws Exception {
        java.util.List<Reading> rows = java.util.List.of(new Reading(1, "2026-11-01T08:05:51Z"), new Reading(2, "2026-11-01T08:09:50Z"));
        JDogoHttpMessageConverter converter = new JDogoHttpMessageConverter();
        assertFalse(converter.isTimeDeltas());

        ByteArrayOutputStream plain = new ByteArrayOutputStream();
        converter.write(rows, JDogoHttpMessageConverter.MEDIA_TYPE_JDOGO, plain);
        assertFalse(plain.toString(java.nio.charset.StandardCharsets.UTF_8).contains("+t"));

        converter.setTimeDeltas(true);
        ByteArrayOutputStream compact = new ByteArrayOutputStream();
        converter.write(rows, JDogoHttpMessageConverter.MEDIA_TYPE_JDOGO, compact);
        assertEquals("@k,ts+t\n1,1793520351\n2,239", compact.toString(java.nio.charset.StandardCharsets.UTF_8));
        Reading[] back = converter.read(Reading[].class, new ByteArrayInputStream(compact.toByteArray()));
        assertEquals(rows, java.util.List.of(back));

        ByteArrayOutputStream typed = new ByteArrayOutputStream();
        converter.write(rows, JDogoHttpMessageConverter.MEDIA_TYPE_TYPED, typed);
        String typedText = typed.toString(java.nio.charset.StandardCharsets.UTF_8);
        assertTrue(typedText.startsWith("!JDOGO/2 @doc\n"));
        assertFalse(typedText.contains("+t"));

        JDogoProperties properties = new JDogoProperties();
        assertFalse(properties.isTimeDeltas());
        properties.setTimeDeltas(true);
        assertTrue(properties.isTimeDeltas());
    }
}
