package com.jdogo.api;

import static org.junit.jupiter.api.Assertions.*;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import com.jdogo.api.type.TypeReference;

public class TypeReferenceTest {

    @Test
    public void testCapturesGenericListType() {
        TypeReference<List<String>> typeRef = new TypeReference<>() {};
        assertEquals("java.util.List<java.lang.String>", typeRef.getType().getTypeName());
    }

    @Test
    public void testCapturesNestedMapType() {
        TypeReference<Map<String, List<Integer>>> typeRef = new TypeReference<>() {};
        assertEquals("java.util.Map<java.lang.String, java.util.List<java.lang.Integer>>", typeRef.getType().getTypeName());
    }

    @Test
    public void testDirectInstantiationThrows() {
        assertThrows(IllegalArgumentException.class, () -> new RawTypeReference());
    }

    @SuppressWarnings("rawtypes")
    private static class RawTypeReference extends TypeReference {
    }
}
