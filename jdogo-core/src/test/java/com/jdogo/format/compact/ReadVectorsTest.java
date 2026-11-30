package com.jdogo.format.compact;

import com.jdogo.api.JDogoMapper;
import com.jdogo.core.doc.DocCodec;
import com.jdogo.core.mapper.JDogoCoreMapper;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** The default reader (the mapper), shared with Python loads and TypeScript parse (read_vectors.json). */
class ReadVectorsTest {

    private static Path resolveFixture(String name) {
        Path p1 = Path.of("../spec/fixtures", name);
        if (Files.exists(p1)) return p1;
        Path p2 = Path.of("../../spec/fixtures", name);
        if (Files.exists(p2)) return p2;
        return Path.of("spec/fixtures", name);
    }

    @Test
    @SuppressWarnings("unchecked")
    void sharedReadVectors() throws Exception {
        JDogoMapper mapper = JDogoCoreMapper.create();
        Map<String, Object> v = (Map<String, Object>) DocCodec.decode(Files.readString(resolveFixture("read_vectors.json")));
        for (Map<String, Object> c : (List<Map<String, Object>>) v.get("cases")) {
            String name = (String) c.get("name"), text = (String) c.get("text");
            if ("error".equals(c.get("expected"))) {
                assertThatThrownBy(() -> mapper.decode(text, Object.class)).as(name).isInstanceOf(RuntimeException.class);
            } else {
                assertThat(mapper.decode(text, Object.class)).as(name).isEqualTo(c.get("expected"));
            }
        }
    }
}
