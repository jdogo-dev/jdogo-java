package com.jdogo.format.arrow;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.StringReader;
import java.io.StringWriter;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class ArrowJDogoBridgeTest {

    @Test
    @DisplayName("Streams ArrowColumnBatch to compact tabular JDogo wire format without POJO allocations")
    void testExportToJDogo() throws Exception {
        int[] ids = {101, 102, 103};
        String[] names = {"AAPL", "MSFT", "NVDA"};
        double[] prices = {230.5, 420.25, 135.0};
        boolean[] actives = {true, true, false};

        ArrowColumnVector idVec = new ArrowColumnVector.IntVector("id", ids, null);
        ArrowColumnVector nameVec = new ArrowColumnVector.StringVector("symbol", names);
        ArrowColumnVector priceVec = new ArrowColumnVector.DoubleVector("price", prices, null);
        ArrowColumnVector activeVec = new ArrowColumnVector.BooleanVector("active", actives, null);

        ArrowColumnBatch batch = new ArrowColumnBatch(List.of(idVec, nameVec, priceVec, activeVec));

        StringWriter sw = new StringWriter();
        ArrowJDogoBridge.exportToJDogo(batch, sw);
        String wire = sw.toString();

        assertThat(wire).startsWith("@id,symbol,price,active\n");
        assertThat(wire).contains("101|AAPL|230.5|true\n");
        assertThat(wire).contains("103|NVDA|135.0|false\n");
    }

    @Test
    @DisplayName("Imports JDogo tabular stream directly into typed column vectors")
    void testImportFromJDogo() throws Exception {
        String input = """
                @id,symbol,price,active
                101|AAPL|230.5|true
                102|MSFT|420.25|true
                103|NVDA|135.0|false
                """;

        List<Class<?>> types = List.of(Integer.class, String.class, Double.class, Boolean.class);
        ArrowColumnBatch batch = ArrowJDogoBridge.importFromJDogo(new StringReader(input), types);

        assertThat(batch.getColumnCount()).isEqualTo(4);
        assertThat(batch.getRowCount()).isEqualTo(3);

        ArrowColumnVector.IntVector idVec = (ArrowColumnVector.IntVector) batch.getVector("id");
        ArrowColumnVector.StringVector symVec = (ArrowColumnVector.StringVector) batch.getVector("symbol");
        ArrowColumnVector.DoubleVector priceVec = (ArrowColumnVector.DoubleVector) batch.getVector("price");
        ArrowColumnVector.BooleanVector actVec = (ArrowColumnVector.BooleanVector) batch.getVector("active");

        assertThat(idVec.get(0)).isEqualTo(101);
        assertThat(symVec.get(1)).isEqualTo("MSFT");
        assertThat(priceVec.get(2)).isEqualTo(135.0);
        assertThat(actVec.get(2)).isFalse();
    }
}
