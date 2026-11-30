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
}
