package com.jdogo.core.doc;

/**
 * Service Provider Interface (SPI) for custom scalar and domain object conversions in JDogo 2.0.
 *
 * <p>Enables direct serialization and deserialization of domain types (such as {@link java.time.Instant},
 * {@link java.util.UUID}, or custom value objects) without intermediate conversion to Map/JSON.
 *
 * @param <T> the target type handled by this adapter
 */
public interface DocTypeAdapter<T> {

    /**
     * The class type handled by this adapter.
     */
    Class<T> targetType();

    /**
     * Serializes the object instance to a string token or document representation.
     */
    String serialize(T value);

    /**
     * Deserializes the string token back into an instance of type {@code T}.
     */
    T deserialize(String text);
}
