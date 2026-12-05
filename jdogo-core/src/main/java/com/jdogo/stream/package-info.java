/**
 * Streaming JDogo tables row by row, the same in every JDogo SDK: {@link com.jdogo.stream.StreamReader} and
 * {@link com.jdogo.stream.StreamWriter}. Java also has an event visitor ({@link com.jdogo.stream.Streams#parse})
 * and a columnar reader ({@link com.jdogo.stream.Streams#columnar}). Stable.
 *
 * <p>Errors in the text are {@link com.jdogo.api.exception.JDogoDeserializationException}, and limits are
 * {@link com.jdogo.api.exception.SecurityLimitExceededException}, as with {@link com.jdogo.JDogo#decode(String)}.
 */
package com.jdogo.stream;
