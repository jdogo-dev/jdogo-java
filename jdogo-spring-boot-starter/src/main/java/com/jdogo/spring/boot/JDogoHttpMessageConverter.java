package com.jdogo.spring.boot;

import com.fasterxml.jackson.databind.JavaType;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.jdogo.api.JDogoConfig;
import com.jdogo.api.JDogoMapper;
import com.jdogo.core.doc.DocCodec;
import com.jdogo.core.mapper.JDogoCoreMapper;
import org.springframework.http.HttpInputMessage;
import org.springframework.http.HttpOutputMessage;
import org.springframework.http.MediaType;
import org.springframework.http.converter.AbstractGenericHttpMessageConverter;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.http.converter.HttpMessageNotWritableException;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.lang.reflect.Type;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;

/**
 * Reads and writes request and response bodies as JDogo 2.x documents, the same bytes the Python and
 * TypeScript middleware send, so services in all three languages can talk to each other.
 *
 * <p>Your types are bound with the application's Jackson {@link ObjectMapper}, so Jackson annotations,
 * date settings and modules apply exactly as they do for JSON. Only the text on the wire changes.
 *
 * <p>Handles {@code application/jdogo}, {@code application/jdogo+compact}, {@code application/jdogo+typed}
 * and {@code application/x-jdogo} (the name in the specification).
 */
public class JDogoHttpMessageConverter extends AbstractGenericHttpMessageConverter<Object> {

    public static final String MEDIA_TYPE_JDOGO = "application/jdogo";
    public static final String MEDIA_TYPE_COMPACT = "application/jdogo+compact";
    public static final String MEDIA_TYPE_TYPED = "application/jdogo+typed";
    public static final String MEDIA_TYPE_SPEC = "application/x-jdogo";

    private static final String TYPED_MARKER = "!JDOGO/2 @doc\n";

    private final JDogoMapper mapper;
    private final ObjectMapper objectMapper;
    private final JDogoConfig limits;
    private volatile boolean timeDeltas;

    public JDogoHttpMessageConverter() {
        this(JDogoCoreMapper.create());
    }

    public JDogoHttpMessageConverter(JDogoMapper mapper) {
        this(mapper, new ObjectMapper().findAndRegisterModules(), JDogoConfig.defaults());
    }

    public JDogoHttpMessageConverter(JDogoMapper mapper, Charset defaultCharset) {
        this(mapper);
        setDefaultCharset(defaultCharset);
    }

    /**
     * @param objectMapper binds request and response objects (Spring Boot passes its own)
     * @param limits       nesting depth and collection size limits applied when reading
     */
    public JDogoHttpMessageConverter(JDogoMapper mapper, ObjectMapper objectMapper, JDogoConfig limits) {
        super(MediaType.parseMediaType(MEDIA_TYPE_JDOGO),
                MediaType.parseMediaType(MEDIA_TYPE_COMPACT),
                MediaType.parseMediaType(MEDIA_TYPE_TYPED),
                MediaType.parseMediaType(MEDIA_TYPE_SPEC));
        setDefaultCharset(StandardCharsets.UTF_8);
        this.mapper = mapper;
        this.objectMapper = objectMapper != null ? objectMapper : new ObjectMapper().findAndRegisterModules();
        this.limits = limits != null ? limits : JDogoConfig.defaults();
    }

    public JDogoMapper getMapper() {
        return mapper;
    }

    /** Whether compact responses write columns of UTC timestamps as {@code +t} / {@code +t3} differences. */
    public boolean isTimeDeltas() {
        return timeDeltas;
    }

    /**
     * Spec 2.2 time columns for compact responses ({@code jdogo.time-deltas}); readers before JDogo 2.3 reject
     * them. Typed responses are written without them. Default false.
     */
    public void setTimeDeltas(boolean timeDeltas) {
        this.timeDeltas = timeDeltas;
    }

    /** The response text: the compact document, or the typed marker and the document without time columns. */
    private String encodeBody(Object value, boolean typed) {
        Object tree = objectMapper.convertValue(value, Object.class);
        if (typed) return TYPED_MARKER + DocCodec.encode(tree);
        return timeDeltas ? DocCodec.encode(tree, new DocCodec.EncodeOptions(true)) : DocCodec.encode(tree);
    }

    @Override
    protected boolean supports(Class<?> clazz) {
        return true;
    }

    @Override
    public Object read(Type type, Class<?> contextClass, HttpInputMessage inputMessage)
            throws IOException, HttpMessageNotReadableException {
        return readTree(inputMessage.getBody(), objectMapper.constructType(type == null ? Object.class : type),
                inputMessage);
    }

    @Override
    protected Object readInternal(Class<?> clazz, HttpInputMessage inputMessage)
            throws IOException, HttpMessageNotReadableException {
        return readTree(inputMessage.getBody(), objectMapper.constructType(clazz), inputMessage);
    }

    private Object readTree(InputStream body, JavaType target, HttpInputMessage inputMessage) throws IOException {
        String text;
        try {
            text = com.jdogo.core.doc.Utf8.decode(body.readAllBytes());
        } catch (IllegalArgumentException e) {
            throw new HttpMessageNotReadableException("Invalid JDogo body: " + e.getMessage(), e, inputMessage);
        }
        if (text.startsWith(TYPED_MARKER)) {
            text = text.substring(TYPED_MARKER.length());
        }
        Object tree;
        try {
            tree = DocCodec.decode(text, limits.getMaxDepth(), limits.getMaxCollectionSize());
        } catch (IllegalArgumentException e) {
            if (String.valueOf(e.getMessage()).startsWith("Maximum") || !DocCodec.looksV1(text)) {
                throw new HttpMessageNotReadableException("Invalid JDogo body: " + e.getMessage(), e, inputMessage);
            }
            // Not a 2.x document: a 1.x body from an older client, which the mapper still reads
            try {
                return mapper.read(new java.io.ByteArrayInputStream(text.getBytes(StandardCharsets.UTF_8)), target.getRawClass());
            } catch (RuntimeException legacy) {
                throw new HttpMessageNotReadableException("Invalid JDogo body: " + e.getMessage(), e, inputMessage);
            }
        }
        try {
            return objectMapper.convertValue(tree, target);
        } catch (RuntimeException e) {
            throw new HttpMessageNotReadableException("JDogo body does not match " + target + ": " + e.getMessage(), e, inputMessage);
        }
    }

    @Override
    protected void writeInternal(Object value, Type type, HttpOutputMessage outputMessage)
            throws IOException, HttpMessageNotWritableException {
        MediaType contentType = outputMessage.getHeaders().getContentType();
        boolean typed = contentType != null && contentType.isCompatibleWith(MediaType.parseMediaType(MEDIA_TYPE_TYPED));
        String text;
        try {
            text = encodeBody(value, typed);
        } catch (RuntimeException e) {
            throw new HttpMessageNotWritableException("Could not write JDogo: " + e.getMessage(), e);
        }
        outputMessage.getBody().write(text.getBytes(StandardCharsets.UTF_8));
    }

    // Plain helpers for use outside Spring MVC.

    public boolean canRead(Class<?> clazz, String mediaType) {
        return isSupportedMediaType(mediaType);
    }

    public boolean canWrite(Class<?> clazz, String mediaType) {
        return isSupportedMediaType(mediaType);
    }

    public boolean isSupportedMediaType(String mediaType) {
        if (mediaType == null || mediaType.isBlank()) return false;
        try {
            MediaType type = MediaType.parseMediaType(mediaType);
            return !type.isWildcardType() && !type.isWildcardSubtype()
                    && getSupportedMediaTypes().stream().anyMatch(m -> m.includes(type));
        } catch (RuntimeException e) {
            return false;
        }
    }

    public <T> T read(Class<T> clazz, InputStream inputStream) throws IOException {
        return clazz.cast(readTree(inputStream, objectMapper.constructType(clazz), null));
    }

    public void write(Object t, String contentType, OutputStream outputStream) throws IOException {
        String text = encodeBody(t, contentType != null && contentType.startsWith(MEDIA_TYPE_TYPED));
        outputStream.write(text.getBytes(StandardCharsets.UTF_8));
    }
}
