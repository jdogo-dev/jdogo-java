package com.jdogo.format.compact;

import com.jdogo.api.FormatMode;
import com.jdogo.api.JDogoConfig;
import com.jdogo.core.mapper.JDogoCoreMapper;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.*;

import static org.assertj.core.api.Assertions.assertThat;

class PropertyBasedRoundTripTest {

    public record FuzzRecord(
            UUID uuid,
            int intVal,
            long longVal,
            double doubleVal,
            boolean boolVal,
            String textVal,
            List<String> tags
    ) {}

    private static final String[] ALPHABETS = {
            "hello",
            "world | with | pipes",
            "line1\nline2\r\nline3",
            "tabs\tand\tspaced",
            "quoted \"string\" here",
            "special chars: @#$%^&*()_+-=[]{}|;':\",./<>?",
            "unicode: 日本語 漢字 العربية 🚀 ✨ 🐱",
            "",
            "   spaces   "
    };

    @Test
    @DisplayName("Property-based fuzzing test verifies lossless round-trips on 100 randomized complex records")
    void testRandomizedRecordsRoundTrip() {
        JDogoConfig config = JDogoConfig.builder()
                .formatMode(FormatMode.COMPACT)
                .build();
        JDogoCoreMapper mapper = JDogoCoreMapper.create(config);

        Random random = new Random(42); // Deterministic seed for reproducible tests

        for (int i = 0; i < 100; i++) {
            UUID uuid = UUID.randomUUID();
            int intVal = random.nextInt();
            long longVal = random.nextLong();
            double doubleVal = Math.round(random.nextDouble() * 10000.0) / 100.0;
            boolean boolVal = random.nextBoolean();
            String textVal = ALPHABETS[random.nextInt(ALPHABETS.length)];

            int tagCount = random.nextInt(4);
            List<String> tags = new ArrayList<>();
            for (int t = 0; t < tagCount; t++) {
                tags.add(ALPHABETS[random.nextInt(ALPHABETS.length)]);
            }

            FuzzRecord original = new FuzzRecord(uuid, intVal, longVal, doubleVal, boolVal, textVal, tags);

            String encoded = mapper.encode(original);
            assertThat(encoded).isNotEmpty();

            FuzzRecord decoded = mapper.decode(encoded, FuzzRecord.class);
            assertThat(decoded).isNotNull();
            assertThat(decoded.uuid()).isEqualTo(original.uuid());
            assertThat(decoded.intVal()).isEqualTo(original.intVal());
            assertThat(decoded.longVal()).isEqualTo(original.longVal());
            assertThat(decoded.doubleVal()).isEqualTo(original.doubleVal());
            assertThat(decoded.boolVal()).isEqualTo(original.boolVal());
            assertThat(decoded.textVal()).isEqualTo(original.textVal());
            assertThat(decoded.tags()).isEqualTo(original.tags());
        }
    }

    @Test
    @DisplayName("Property-based test on lists of fuzz records")
    void testRandomizedListRoundTrip() {
        JDogoConfig config = JDogoConfig.builder()
                .formatMode(FormatMode.COMPACT)
                .build();
        JDogoCoreMapper mapper = JDogoCoreMapper.create(config);

        Random random = new Random(1337);
        List<FuzzRecord> originalList = new ArrayList<>();
        for (int i = 0; i < 25; i++) {
            originalList.add(new FuzzRecord(
                    UUID.randomUUID(),
                    random.nextInt(10000),
                    random.nextLong(),
                    Math.round(random.nextDouble() * 100.0) / 10.0,
                    random.nextBoolean(),
                    "Item " + i + ": " + ALPHABETS[random.nextInt(ALPHABETS.length)],
                    List.of("tagA", "tagB")
            ));
        }

        String encoded = mapper.encode(originalList);
        FuzzRecord[] decodedArray = mapper.decode(encoded, FuzzRecord[].class);

        assertThat(decodedArray).hasSameSizeAs(originalList);
        for (int i = 0; i < originalList.size(); i++) {
            assertThat(decodedArray[i].uuid()).isEqualTo(originalList.get(i).uuid());
            assertThat(decodedArray[i].intVal()).isEqualTo(originalList.get(i).intVal());
            assertThat(decodedArray[i].textVal()).isEqualTo(originalList.get(i).textVal());
        }
    }
}
