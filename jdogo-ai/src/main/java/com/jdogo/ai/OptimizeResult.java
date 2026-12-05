package com.jdogo.ai;

/**
 * The text to send and the receipt that explains it, from {@link JDogoAI#optimize(Object)}.
 *
 * @param text    JDogo text, or compact JSON when that costs fewer tokens; every JDogo reader reads both
 * @param receipt what was measured and why this text was chosen
 */
public record OptimizeResult(String text, Receipt receipt) {}
