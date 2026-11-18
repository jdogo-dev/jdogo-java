package com.jdogo.ai.optimizer;

import org.junit.jupiter.api.Test;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

public class JDogoGbnfGeneratorTest {

    public record StockQuote(String symbol, double price, int volume, boolean active) {}

    @Test
    public void testGenericGrammar() {
        String grammar = JDogoGbnfGenerator.generateGenericGrammar();
        assertNotNull(grammar);
        assertTrue(grammar.contains("root ::="));
        assertTrue(grammar.contains("header ::= \"@\" ident"));
        assertTrue(grammar.contains("cell ::="));
    }

    @Test
    public void testTableGrammar() {
        String grammar = JDogoGbnfGenerator.generateTableGrammar(List.of("id", "name", "email"));
        assertNotNull(grammar);
        assertTrue(grammar.contains("header ::= \"@id,name,email\""));
        assertTrue(grammar.contains("row ::= cell \",\" cell \",\" cell"));
    }

    @Test
    public void testSchemaGrammar() {
        String grammar = JDogoGbnfGenerator.generateSchemaGrammar(StockQuote.class);
        assertNotNull(grammar);
        assertTrue(grammar.contains("@symbol,price,volume,active") || grammar.contains("symbol"));
        assertTrue(grammar.contains("col-price"));
        assertTrue(grammar.contains("col-volume"));
        assertTrue(grammar.contains("float-val"));
        assertTrue(grammar.contains("int-val"));
        assertTrue(grammar.contains("bool-val"));
    }
}
