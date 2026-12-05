package com.jdogo.ai;

import com.jdogo.api.Beta;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.Arrays;
import java.util.Set;
import java.util.TreeSet;

import static org.assertj.core.api.Assertions.assertThat;

/** 3.0: the stable part of JDogoAI is the same five calls as every SDK; everything else is @Beta. */
class JDogoAIStableSurfaceTest {

    @Test
    void onlyTheCoreCallsAreStable() {
        Set<String> stable = new TreeSet<>();
        for (Method m : JDogoAI.class.getDeclaredMethods()) {
            if (Modifier.isPublic(m.getModifiers()) && !m.isAnnotationPresent(Beta.class)) stable.add(m.getName());
        }
        for (Field f : JDogoAI.class.getDeclaredFields()) {
            if (Modifier.isPublic(f.getModifiers()) && !f.isAnnotationPresent(Beta.class)) stable.add(f.getName());
        }
        assertThat(stable).containsExactlyInAnyOrder("optimize", "onReceipt", "ask");
    }

    @Test
    void stableNestedTypes() {
        Set<String> stable = new TreeSet<>();
        Arrays.stream(JDogoAI.class.getDeclaredClasses())
                .filter(c -> Modifier.isPublic(c.getModifiers()) && !c.isAnnotationPresent(Beta.class))
                .forEach(c -> stable.add(c.getSimpleName()));
        assertThat(stable).containsExactlyInAnyOrder("AskResult", "AskOptions", "LLMCaller");
    }

    @Test
    void stabilityMarksAreVisibleAtRuntime() {
        assertThat(OptimizationResult.class.isAnnotationPresent(Beta.class)).isTrue();
    }
}
