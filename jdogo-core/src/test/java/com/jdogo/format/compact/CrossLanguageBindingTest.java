package com.jdogo.format.compact;

import com.jdogo.api.JDogoConfig;
import com.jdogo.api.JDogoMapper;
import com.jdogo.api.type.TypeReference;
import com.jdogo.core.doc.DocCodec;
import com.jdogo.core.mapper.JDogoCoreMapper;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** The Java mapper writes and reads the same 2.x documents as the Python and TypeScript SDKs. */
class CrossLanguageBindingTest {

    public enum Role { ADMIN, EDITOR }
    public record Address(String city, String zip) {}
    public record User(int id, String name, String zip, Role role, boolean active, List<String> tags,
                       Address address, Optional<String> note, LocalDate joined) {}

    public static class Bean {
        private long id;
        private String label;
        private Set<String> flags;
        public long getId() { return id; }
        public void setId(long id) { this.id = id; }
        public String getLabel() { return label; }
        public void setLabel(String label) { this.label = label; }
        public Set<String> getFlags() { return flags; }
        public void setFlags(Set<String> flags) { this.flags = flags; }
    }

    private final JDogoMapper mapper = JDogoCoreMapper.create(
            JDogoConfig.builder().allowPolymorphicPrefix("com.jdogo.").build());

    private final List<User> users = List.of(
            new User(1, "Ana", "007", Role.ADMIN, true, List.of("a", "b"), new Address("Paris", "75001"),
                    Optional.empty(), LocalDate.parse("2026-01-02")),
            new User(2, "Bo, Jr", "x", Role.EDITOR, false, List.of(), new Address("Oslo", "0150"),
                    Optional.of("vip"), LocalDate.parse("2026-03-04")));

    @Test
    void recordsAreWrittenAsDocuments() {
        String text = mapper.encode(users);
        Object tree = DocCodec.decode(text);   // what jdogo.loads / parse see
        assertThat(tree).isInstanceOf(List.class);
        @SuppressWarnings("unchecked") Map<String, Object> first = ((List<Map<String, Object>>) tree).get(0);
        assertThat(first).containsEntry("zip", "007").containsEntry("role", "ADMIN")
                .containsEntry("joined", "2026-01-02").containsEntry("note", null);
        assertThat(first.get("address")).isEqualTo(Map.of("city", "Paris", "zip", "75001"));
    }

    @Test
    void recordsRoundTrip() {
        List<User> back = mapper.decode(mapper.encode(users), new TypeReference<List<User>>() {});
        assertThat(back).isEqualTo(users);
        assertThat(mapper.decode(mapper.encode(users.get(1)), User.class)).isEqualTo(users.get(1));
    }

    @Test
    void readsWhatTheOtherSdksWrite() {
        // jdogo.dumps([...]) in Python: ids as steps, a quoted number-like string
        String py = "@id+,name,zip\n1,Ana,\"007\"\n1,Bo,x\n1,Cy,y\n1,Di,z";
        record Row(int id, String name, String zip) {}
        List<Row> rows = JDogoCoreMapper.create(JDogoConfig.builder().allowPolymorphicPrefix("com.jdogo.").build())
                .decode(py, new TypeReference<List<Row>>() {});
        assertThat(rows).extracting(Row::id).containsExactly(1, 2, 3, 4);
        assertThat(rows.get(0).zip()).isEqualTo("007");
    }

    @Test
    void beansRoundTrip() {
        Bean b = new Bean();
        b.setId(9);
        b.setLabel("x");
        b.setFlags(Set.of("on"));
        Bean back = mapper.decode(mapper.encode(b), Bean.class);
        assertThat(back.getId()).isEqualTo(9);
        assertThat(back.getLabel()).isEqualTo("x");
        assertThat(back.getFlags()).containsExactly("on");
    }

    @Test
    void wrongShapesFailLoudly() {
        assertThatThrownBy(() -> mapper.decode("@id,name\nabc,Ana\nb,Bo", new TypeReference<List<User>>() {}))
                .hasMessageContaining("Cannot bind");
        assertThatThrownBy(() -> mapper.decode("{id:1.5}", User.class)).hasMessageContaining("whole number");
    }

    @Test
    void legacyTextStillReads() {
        record Row(int id, String name) {}
        Row r = JDogoCoreMapper.create(JDogoConfig.builder().allowPolymorphicPrefix("com.jdogo.").build())
                .decode("@id,name\n3|C", Row.class);
        assertThat(r).isEqualTo(new Row(3, "C"));
    }

    @Test
    void uuids() {
        record Id(UUID id) {}
        UUID u = UUID.randomUUID();
        assertThat(mapper.decode(mapper.encode(new Id(u)), Id.class)).isEqualTo(new Id(u));
    }

    @Test
    void bytesAreWrittenAsBase64Strings() {
        record Blob(byte[] data) {}
        String text = com.jdogo.core.doc.DocCodec.encode(com.jdogo.core.doc.DocBinder.toTree(new Blob(new byte[] {(byte) 0xFB, (byte) 0xFF, 0x01})));
        assertThat(text).isEqualTo("{data:-_8B}");
        assertThat(com.jdogo.core.doc.DocCodec.decode(text)).isEqualTo(Map.of("data", "-_8B"));
    }
}
