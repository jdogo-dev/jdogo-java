package com.jdogo;

import com.jdogo.api.exception.JDogoDeserializationException;
import com.jdogo.api.exception.JDogoException;
import com.jdogo.api.exception.SecurityLimitExceededException;
import com.jdogo.core.doc.DocCodec;
import com.jdogo.core.mapper.JDogoCoreMapper;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** 3.0: the stable core of jdogo-core. */
class JDogoTest {

    record Order(long id, String sku, int qty) {}

    private static List<Map<String, Object>> rows() {
        List<Map<String, Object>> out = new ArrayList<>();
        for (int i = 0; i < 5; i++) {
            Map<String, Object> r = new LinkedHashMap<>();
            r.put("id", 1000 + i);
            r.put("city", i % 2 == 0 ? "Berlin" : "Paris");
            r.put("at", "2026-11-01T08:0" + i + ":00Z");
            out.add(r);
        }
        return out;
    }

    @Test
    void compactIsTheDocumentEveryReaderReads() {
        List<Map<String, Object>> data = rows();
        String text = JDogo.encode(data);
        assertThat(text).isEqualTo(DocCodec.encode(data));
        assertThat(JDogo.decode(text)).isEqualTo(data);
        assertThat(JDogo.decode(text.getBytes(java.nio.charset.StandardCharsets.UTF_8))).isEqualTo(data);
    }

    @Test
    void modes() {
        List<Map<String, Object>> data = rows();
        String readable = JDogo.encode(data, JDogo.EncodeOptions.of(JDogo.Mode.READABLE));
        assertThat(readable).isEqualTo(DocCodec.encodeLegibleKeys(data));
        assertThat(JDogo.decode(readable)).isEqualTo(data);

        String typed = JDogo.encode(data, JDogo.EncodeOptions.of(JDogo.Mode.TYPED));
        assertThat(typed).startsWith("!JDOGO/2 @doc\n");
        assertThat(JDogo.decode(typed)).isEqualTo(data);

        String deltas = JDogo.encode(data, new JDogo.EncodeOptions(JDogo.Mode.COMPACT, true));
        assertThat(deltas).contains("+t");
        assertThat(JDogo.decode(deltas)).isEqualTo(data);

        assertThatThrownBy(() -> new JDogo.EncodeOptions(JDogo.Mode.READABLE, true))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void recordsEncodeAsTheirFields() {
        String text = JDogo.encode(List.of(new Order(1, "A-1", 2), new Order(2, "B-7", 1)));
        assertThat(text).isEqualTo(JDogoCoreMapper.create().encode(List.of(new Order(1, "A-1", 2), new Order(2, "B-7", 1))));
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> back = (List<Map<String, Object>>) JDogo.decode(text);
        assertThat(back).hasSize(2);
        assertThat(back.get(1).get("sku")).isEqualTo("B-7");
    }

    @Test
    void typedDecode() {
        List<Order> orders = List.of(new Order(1, "A-1", 2), new Order(2, "B-7", 1));
        String text = JDogo.encode(orders);
        assertThat(JDogo.decodeList(text, Order.class)).isEqualTo(orders);
        assertThat(JDogo.decode(JDogo.encode(orders.get(1)), Order.class)).isEqualTo(orders.get(1));
        assertThatThrownBy(() -> JDogo.decodeList("{a:1}", Order.class)).isInstanceOf(JDogoDeserializationException.class);
    }

    @Test
    void sameAsEverySdk() {
        // fixtures/api_vectors.json (spec): null is '~'; a bare '@' is the 1.x empty list; too deep is a limit
        assertThat(JDogo.encode(null)).isEqualTo("~");
        assertThat(JDogo.decode("@")).isEqualTo(List.of());
        String deep = "[".repeat(65) + "1" + "]".repeat(65);
        assertThatThrownBy(() -> JDogo.decode(deep)).isInstanceOf(SecurityLimitExceededException.class);
    }

    @Test
    void readsOneDotXText() {
        // Spec 2.1 rule 10.3: text written by 1.x still reads.
        assertThat(JDogo.decode("@id,name\n1|Ana\n2|Bo")).isEqualTo(List.of(Map.of("id", 1, "name", "Ana"), Map.of("id", 2, "name", "Bo")));
    }

    @Test
    void errorsAreJDogoExceptions() {
        assertThatThrownBy(() -> JDogo.decode("{bad"))
                .isInstanceOf(JDogoDeserializationException.class)
                .isInstanceOf(JDogoException.class);
        Object deep = "leaf";
        for (int i = 0; i < 70; i++) deep = List.of(deep);
        Object tooDeep = deep;
        assertThatThrownBy(() -> JDogo.encode(tooDeep)).isInstanceOf(SecurityLimitExceededException.class);
    }

    @Test
    void version() {
        assertThat(JDogo.version()).isNotBlank();
        assertThat(JDogo.MAX_DEPTH).isEqualTo(64);
    }
}
