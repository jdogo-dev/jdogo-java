package com.jdogo.spring.ai;

import com.jdogo.core.doc.JDogoVisitor;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

public class JDogoSpringAiEnhancementsTest {

    @Test
    public void testToolCallCompaction() {
        JDogoToolCallCompactor compactor = new JDogoToolCallCompactor();
        List<Map<String, Object>> tools = List.of(
                Map.of("id", 101, "action", "fetch_user", "success", true),
                Map.of("id", 102, "action", "update_user", "success", false)
        );

        String compacted = compactor.compactToolResponse(tools);
        assertThat(compacted).startsWith("@");

        Object decompacted = compactor.decompactToolArguments(compacted);
        assertThat(decompacted).isInstanceOf(List.class);
        List<?> list = (List<?>) decompacted;
        assertThat(list).hasSize(2);
    }

    @Test
    public void testStreamingLLMParserChunks() {
        List<Long> rows = new ArrayList<>();
        List<Object> cells = new ArrayList<>();
        boolean[] ended = new boolean[1];

        StreamingLLMJDogoParser parser = new StreamingLLMJDogoParser(new JDogoVisitor() {
            @Override
            public void onRowStart(long rowIndex) { rows.add(rowIndex); }
            @Override
            public void onCell(int columnIndex, Object value) { cells.add(value); }
            @Override
            public void onDocumentEnd() { ended[0] = true; }
        });

        // Simulate incoming LLM streaming chunks
        parser.feed("@id,name,score\n");
        parser.feed("1,Alice,9");
        parser.feed("5.5\n");
        parser.feed("2,Bob,88.0\n");
        parser.finish();

        assertThat(ended[0]).isTrue();
        assertThat(rows).containsExactly(0L, 1L);
        assertThat(cells).contains(1, "Alice", 2, "Bob");
    }
}
