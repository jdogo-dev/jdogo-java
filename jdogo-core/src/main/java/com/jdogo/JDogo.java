package com.jdogo;

import com.jdogo.api.FormatMode;
import com.jdogo.api.JDogoConfig;
import com.jdogo.api.JDogoMapper;
import com.jdogo.api.exception.JDogoDeserializationException;
import com.jdogo.api.exception.JDogoException;
import com.jdogo.api.exception.SecurityLimitExceededException;
import com.jdogo.core.doc.DocBinder;
import com.jdogo.core.doc.DocCodec;
import com.jdogo.core.mapper.JDogoCoreMapper;

import java.nio.charset.StandardCharsets;

/**
 * JDogo: send your data to a language model in fewer tokens, and get every value back exactly.
 *
 * <p>The stable core of {@code jdogo-core}. The same calls exist in every JDogo SDK:
 * <pre>{@code
 * String text = JDogo.encode(rows);    // data -> JDogo text, lossless
 * Object back = JDogo.decode(text);    // JDogo text (or JSON) -> maps, lists and scalars
 * }</pre>
 * {@code optimize}, {@code ask} and {@code onReceipt} are in {@code JDogoAI} ({@code jdogo-ai}). To read text into
 * your own records and beans, use {@link #decode(String, Class)} and {@link #decodeList(String, Class)}; for
 * configurable limits, generic types and streams, use {@link JDogoMapper}.
 */
public final class JDogo {

    /** Values nested deeper than this are refused by {@link #encode} and by every JDogo decoder. */
    public static final int MAX_DEPTH = 64;

    /** How {@link #encode(Object, EncodeOptions)} writes text. */
    public enum Mode {
        /** The smallest text (the default). */
        COMPACT,
        /** Full keys and values, for logs; larger than {@code COMPACT}. */
        READABLE,
        /** The compact text after a {@code !JDOGO/2 @doc} line, for readers that want a marker. */
        TYPED
    }

    /**
     * Options for {@link #encode(Object, EncodeOptions)}.
     *
     * @param mode       {@link Mode#COMPACT} (default), {@link Mode#READABLE} or {@link Mode#TYPED}
     * @param timeDeltas compact only: write columns of UTC timestamps as {@code +t} differences. Readers before
     *                   spec 2.2 (JDogo 2.3) reject such text.
     */
    public record EncodeOptions(Mode mode, boolean timeDeltas) {
        /** The defaults: compact, no time deltas. */
        public static final EncodeOptions DEFAULT = new EncodeOptions(Mode.COMPACT, false);

        public EncodeOptions {
            if (mode == null) mode = Mode.COMPACT;
            if (timeDeltas && mode != Mode.COMPACT) {
                throw new IllegalArgumentException("timeDeltas works with Mode.COMPACT only");
            }
        }

        /** Options with this mode and no time deltas. */
        public static EncodeOptions of(Mode mode) {
            return new EncodeOptions(mode, false);
        }
    }

    private static final JDogoMapper COMPACT = JDogoCoreMapper.create();
    private static final JDogoMapper TYPED = JDogoCoreMapper.create(JDogoConfig.builder().formatMode(FormatMode.TYPED).build());

    private JDogo() {}

    /** Write a value (maps, lists, scalars, records or beans) as compact JDogo text. */
    public static String encode(Object value) {
        return encode(value, EncodeOptions.DEFAULT);
    }

    /** Write a value as JDogo text. Every value reads back exactly with {@link #decode(String)}. */
    public static String encode(Object value, EncodeOptions options) {
        EncodeOptions o = options == null ? EncodeOptions.DEFAULT : options;
        try {
            // Refuse what no JDogo decoder reads, so encode never writes text decode would reject.
            DocCodec.checkDepth(value, MAX_DEPTH);
            return switch (o.mode()) {
                case TYPED -> TYPED.encode(value);
                case READABLE -> DocCodec.encodeLegibleKeys(DocBinder.toTree(value, MAX_DEPTH));
                case COMPACT -> o.timeDeltas()
                        ? DocCodec.encode(DocBinder.toTree(value, MAX_DEPTH), new DocCodec.EncodeOptions(true))
                        : value == null ? DocCodec.encode(null) : COMPACT.encode(value); // null is '~', as in every SDK
            };
        } catch (JDogoException e) {
            throw e;
        } catch (RuntimeException e) {
            throw translate(e, false);
        }
    }

    /**
     * Read JDogo text back to values ({@code Map}, {@code List}, {@code String}, numbers, booleans, {@code null}):
     * compact, readable and typed text, any JSON, and text written by JDogo 1.x. Anything else throws
     * {@link JDogoDeserializationException}; nothing is guessed. Safety limits throw
     * {@link SecurityLimitExceededException}. Both are {@link JDogoException}s.
     */
    public static Object decode(String text) {
        try {
            if (isTyped(text)) return TYPED.decode(text, Object.class);
            return COMPACT.decode(text, Object.class);
        } catch (SecurityLimitExceededException e) {
            throw e;
        } catch (JDogoException e) {
            // The mapper wraps a depth or size limit in its generic error; report it as the limit it is.
            for (Throwable t = e.getCause(); t != null; t = t.getCause()) {
                String m = String.valueOf(t.getMessage());
                if (m.startsWith("Maximum") || m.contains("exceeds")) throw new SecurityLimitExceededException(m, e);
            }
            throw e;
        } catch (RuntimeException e) {
            throw translate(e, true);
        }
    }

    private static boolean isTyped(String text) {
        if (text == null) return false;
        int i = 0;
        if (!text.isEmpty() && text.charAt(0) == '\uFEFF') i = 1;
        while (i < text.length() && Character.isWhitespace(text.charAt(i))) i++;
        return text.startsWith("!JDOGO/2", i);
    }

    /**
     * Read JDogo text into one value of your own type: a record, a bean, an enum or a {@code java.time} value
     * ({@code JDogo.decode(text, Invoice.class)}). Fields are matched by name, as {@link #encode} wrote them.
     */
    public static <T> T decode(String text, Class<T> type) {
        Object tree = decode(text);
        try {
            return DocBinder.fromTree(tree, type);
        } catch (JDogoException e) {
            throw e;
        } catch (RuntimeException e) {
            throw new JDogoDeserializationException("cannot read " + type.getSimpleName() + ": " + e.getMessage(), e);
        }
    }

    /** Read a JDogo table (or a JSON array) into a list of your own type: {@code JDogo.decodeList(text, Order.class)}. */
    public static <T> java.util.List<T> decodeList(String text, Class<T> type) {
        Object tree = decode(text);
        if (!(tree instanceof java.util.List<?> rows)) {
            throw new JDogoDeserializationException("expected a table or a list, got " + (tree == null ? "null" : tree.getClass().getSimpleName()));
        }
        java.util.List<T> out = new java.util.ArrayList<>(rows.size());
        try {
            for (Object row : rows) out.add(DocBinder.fromTree(row, type));
        } catch (JDogoException e) {
            throw e;
        } catch (RuntimeException e) {
            throw new JDogoDeserializationException("cannot read " + type.getSimpleName() + ": " + e.getMessage(), e);
        }
        return out;
    }

    /** {@link #decode(String)} for UTF-8 bytes. */
    public static Object decode(byte[] utf8) {
        return decode(new String(utf8, StandardCharsets.UTF_8));
    }

    /** The version of jdogo-core, from its jar manifest ({@code "dev"} when run from classes). */
    public static String version() {
        String v = JDogo.class.getPackage().getImplementationVersion();
        return v != null ? v : "dev";
    }

    private static JDogoException translate(RuntimeException e, boolean decoding) {
        String msg = String.valueOf(e.getMessage());
        if (msg.startsWith("Maximum") || msg.contains("exceeds")) {
            return new SecurityLimitExceededException(msg, e);
        }
        return decoding ? new JDogoDeserializationException(msg, e)
                : new com.jdogo.api.exception.JDogoSerializationException(msg, e);
    }
}
