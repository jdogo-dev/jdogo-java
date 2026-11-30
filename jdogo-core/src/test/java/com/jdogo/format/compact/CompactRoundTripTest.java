package com.jdogo.format.compact;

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

public class CompactRoundTripTest {

    public enum Status { ACTIVE, PENDING, ARCHIVED }

    public record Address(String street, String city, String zip) {}

    public record UserProfile(
            UUID id,
            String username,
            int age,
            BigDecimal balance,
            BigInteger tokens,
            Status status,
            Instant createdAt,
            LocalDate birthDate,
            Address address,
            List<String> tags
    ) {}

    @Test
    public void testScalarRoundTrip() {
        JDogoMapper mapper = JDogoCoreMapper.create(JDogoConfig.builder().formatMode(FormatMode.COMPACT).build());

        assertEquals(12345, mapper.decode(mapper.encode(12345), Integer.class));
        assertEquals("Hello World!", mapper.decode(mapper.encode("Hello World!"), String.class));
        assertEquals(true, mapper.decode(mapper.encode(true), Boolean.class));
        assertEquals(new BigDecimal("1234.5600"), mapper.decode(mapper.encode(new BigDecimal("1234.5600")), BigDecimal.class));
        assertEquals(new BigInteger("999999999999999999999"), mapper.decode(mapper.encode(new BigInteger("999999999999999999999")), BigInteger.class));
        UUID uuid = UUID.randomUUID();
        assertEquals(uuid, mapper.decode(mapper.encode(uuid), UUID.class));
    }

    @Test
    public void testRecordRoundTrip() {
        JDogoMapper mapper = JDogoCoreMapper.create(JDogoConfig.builder().formatMode(FormatMode.COMPACT).build());

        UUID id = UUID.randomUUID();
        Instant now = Instant.parse("2026-11-06T12:00:00Z");
        LocalDate bday = LocalDate.parse("1995-05-20");
        Address addr = new Address("123 Tech Way", "Silicon Valley", "94016");
        List<String> tags = List.of("ai", "serialization", "java");

        UserProfile profile = new UserProfile(
                id,
                "alice_w",
                30,
                new BigDecimal("98765.43"),
                new BigInteger("1000000000"),
                Status.ACTIVE,
                now,
                bday,
                addr,
                tags
        );

        String encoded = mapper.encode(profile);
        assertNotNull(encoded);
        assertTrue(encoded.startsWith("@"));

        UserProfile decoded = mapper.decode(encoded, UserProfile.class);
        assertNotNull(decoded);
        assertEquals(profile.id(), decoded.id());
        assertEquals(profile.username(), decoded.username());
        assertEquals(profile.age(), decoded.age());
        assertEquals(profile.balance(), decoded.balance());
        assertEquals(profile.tokens(), decoded.tokens());
        assertEquals(profile.status(), decoded.status());
        assertEquals(profile.createdAt(), decoded.createdAt());
        assertEquals(profile.birthDate(), decoded.birthDate());
        assertEquals(profile.address(), decoded.address());
        assertEquals(profile.tags(), decoded.tags());
    }

    @Test
    public void testListOfRecordsRoundTrip() {
        JDogoMapper mapper = JDogoCoreMapper.create(JDogoConfig.builder().formatMode(FormatMode.COMPACT).build());

        Address addr1 = new Address("A Street", "City A", "111");
        Address addr2 = new Address("B Street", "City B", "222");

        UserProfile u1 = new UserProfile(UUID.randomUUID(), "user1", 21, new BigDecimal("10.00"), BigInteger.ONE, Status.PENDING, Instant.now(), LocalDate.now(), addr1, List.of("t1"));
        UserProfile u2 = new UserProfile(UUID.randomUUID(), "user2", 22, new BigDecimal("20.00"), BigInteger.TEN, Status.ACTIVE, Instant.now(), LocalDate.now(), addr2, List.of("t2", "t3"));

        List<UserProfile> list = List.of(u1, u2);
        String encoded = mapper.encode(list);
        assertNotNull(encoded);
        assertTrue(encoded.startsWith("@"));

        List<UserProfile> decodedList = mapper.decode(encoded, new TypeReference<List<UserProfile>>() {});
        assertNotNull(decodedList);
        assertEquals(2, decodedList.size());
        assertEquals("user1", decodedList.get(0).username());
        assertEquals("user2", decodedList.get(1).username());
        assertEquals(u1.id(), decodedList.get(0).id());
        assertEquals(u2.id(), decodedList.get(1).id());
        assertEquals("City A", decodedList.get(0).address().city());
    }

    @Test
    public void testMapRoundTrip() {
        JDogoMapper mapper = JDogoCoreMapper.create(JDogoConfig.builder().formatMode(FormatMode.COMPACT).build());

        Map<String, Integer> map = new LinkedHashMap<>();
        map.put("first", 100);
        map.put("second", 200);

        String encoded = mapper.encode(map);
        Map<String, Integer> decoded = mapper.decode(encoded, new TypeReference<Map<String, Integer>>() {});
        assertNotNull(decoded);
        assertEquals(2, decoded.size());
        assertEquals(100, decoded.get("first"));
        assertEquals(200, decoded.get("second"));
    }
}
