package com.jdogo.core.doc;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

public class JDogoVisitorTest {

    @Test
    public void testStreamingVisitorOnTabularData() {
        String doc = "@id,name,score\n1,Alice,95.5\n2,Bob,88.0\n3,Charlie,72.1";

        List<String> headerCols = new ArrayList<>();
        List<Long> rowsStarted = new ArrayList<>();
        List<Long> rowsEnded = new ArrayList<>();
        List<Object> cells = new ArrayList<>();
        boolean[] docBounds = new boolean[2];

        DocCodec.parse(doc, new JDogoVisitor() {
            @Override
            public void onDocumentStart() {
                docBounds[0] = true;
            }

            @Override
            public void onHeader(List<String> columnNames) {
                headerCols.addAll(columnNames);
            }

            @Override
            public void onRowStart(long rowIndex) {
                rowsStarted.add(rowIndex);
            }

            @Override
            public void onCell(int columnIndex, Object value) {
                cells.add(value);
            }

            @Override
            public void onRowEnd(long rowIndex) {
                rowsEnded.add(rowIndex);
            }

            @Override
            public void onDocumentEnd() {
                docBounds[1] = true;
            }
        });

        assertThat(docBounds[0]).isTrue();
        assertThat(docBounds[1]).isTrue();
        assertThat(headerCols).containsExactly("id", "name", "score");
        assertThat(rowsStarted).containsExactly(0L, 1L, 2L);
        assertThat(rowsEnded).containsExactly(0L, 1L, 2L);
        assertThat(cells).hasSize(9);
        assertThat(cells.get(0)).isEqualTo(1);
        assertThat(cells.get(1)).isEqualTo("Alice");
    }

    @Test
    public void testStreamingVisitorOnScalar() {
        boolean[] bounds = new boolean[2];
        Object[] val = new Object[1];

        DocCodec.parse("\"hello world\"", new JDogoVisitor() {
            @Override
            public void onDocumentStart() { bounds[0] = true; }
            @Override
            public void onScalarOrTree(Object root) { val[0] = root; }
            @Override
            public void onDocumentEnd() { bounds[1] = true; }
        });

        assertThat(bounds[0]).isTrue();
        assertThat(bounds[1]).isTrue();
        assertThat(val[0]).isEqualTo("hello world");
    }
}
