package com.jdogo.format.typed;

import static org.junit.jupiter.api.Assertions.*;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.time.*;
import java.util.*;

import org.junit.jupiter.api.Test;

import com.jdogo.api.FormatMode;
import com.jdogo.api.JDogoConfig;
import com.jdogo.api.JDogoMapper;
import com.jdogo.api.type.TypeReference;
import com.jdogo.core.mapper.JDogoCoreMapper;

public class TypedRoundTripTest {

    public enum Priority { HIGH, MEDIUM, LOW }

    public record AuditLog(
            UUID transactionId,
            String action,
            Priority priority,
            BigDecimal amount,
            BigInteger blockIndex,
            Instant timestamp,
            Duration duration,
            LocalDate logDate
    ) {}

    @Test
    public void testTypedObjectRoundTrip() {
        JDogoMapper mapper = JDogoCoreMapper.create(JDogoConfig.builder().formatMode(FormatMode.TYPED).build());

        UUID txId = UUID.randomUUID();
        Instant ts = Instant.parse("2026-11-06T15:30:00Z");
        Duration dur = Duration.ofMinutes(15);
        LocalDate date = LocalDate.parse("2026-11-06");

        AuditLog log = new AuditLog(
                txId,
                "ORDER_SETTLEMENT",
                Priority.HIGH,
                new BigDecimal("12999.9500"),
                new BigInteger("888777666555"),
                ts,
                dur,
                date
        );

        String encoded = mapper.encode(log);
        assertNotNull(encoded);
        assertTrue(encoded.startsWith("!JDOGO/2 @mode TYPED @schema AuditLog#1"));
        assertTrue(encoded.contains("amount:big_decimal"));

        AuditLog decoded = mapper.decode(encoded, AuditLog.class);
        assertNotNull(decoded);
        assertEquals(log.transactionId(), decoded.transactionId());
        assertEquals(log.action(), decoded.action());
        assertEquals(log.priority(), decoded.priority());
        assertEquals(log.amount(), decoded.amount());
        assertEquals(log.blockIndex(), decoded.blockIndex());
        assertEquals(log.timestamp(), decoded.timestamp());
        assertEquals(log.duration(), decoded.duration());
        assertEquals(log.logDate(), decoded.logDate());
    }

    @Test
    public void testTypedListRoundTrip() {
        JDogoMapper mapper = JDogoCoreMapper.create(JDogoConfig.builder().formatMode(FormatMode.TYPED).build());

        AuditLog log1 = new AuditLog(UUID.randomUUID(), "ACT_1", Priority.LOW, BigDecimal.ONE, BigInteger.ONE, Instant.now(), Duration.ofSeconds(5), LocalDate.now());
        AuditLog log2 = new AuditLog(UUID.randomUUID(), "ACT_2", Priority.HIGH, BigDecimal.TEN, BigInteger.TEN, Instant.now(), Duration.ofSeconds(10), LocalDate.now());

        List<AuditLog> list = List.of(log1, log2);
        String encoded = mapper.encode(list);
        assertTrue(encoded.startsWith("!JDOGO/2 @mode TYPED @schema AuditLog#1"));

        List<AuditLog> decoded = mapper.decode(encoded, new TypeReference<List<AuditLog>>() {});
        assertEquals(2, decoded.size());
        assertEquals("ACT_1", decoded.get(0).action());
        assertEquals("ACT_2", decoded.get(1).action());
        assertEquals(log1.transactionId(), decoded.get(0).transactionId());
    }
}
