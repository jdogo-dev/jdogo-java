package com.jdogo.ai;

import static org.junit.jupiter.api.Assertions.*;

import org.junit.jupiter.api.Test;

/** ground() strips a trailing "respond with only ..." instruction; the pattern must stay linear on long input. */
class TrailingRegexTest {

    @Test
    void sameResults() {
        assertEquals("How many orders shipped? First list the id of every matching row, separated by commas. "
                + "Then write a final line exactly: Count: <number>",
                JDogoAI.ground("How many orders shipped? Respond with only the number.", "id"));
        assertEquals("How many orders shipped?",
                JDogoAI.ground("How many orders shipped   reply with only a number  ", "id").split(" First")[0]);
    }

    @Test
    void linearOnLongInput() {
        for (String q : new String[] {"answer with only" + " ".repeat(50000) + "x?y", " ".repeat(50000) + "x",
                "How many" + "\t".repeat(50000)}) {
            long t = System.nanoTime();
            JDogoAI.ground(q, "id");
            long ms = (System.nanoTime() - t) / 1_000_000;
            assertTrue(ms < 500, q.length() + "-character question took " + ms + " ms");
        }
    }
}
