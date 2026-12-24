package com.jdogo.spring.boot;

import com.jdogo.api.FormatMode;
import com.jdogo.api.JDogoMapper;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.boot.test.context.runner.WebApplicationContextRunner;
import org.springframework.http.converter.HttpMessageConverter;
import org.springframework.http.converter.StringHttpMessageConverter;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class JDogoAutoConfigurationContextTest {

    private final WebApplicationContextRunner web = new WebApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(JDogoAutoConfiguration.class));

    @Test
    void bindsPropertiesAndCreatesMapper() {
        web.withPropertyValues("jdogo.max-depth=12", "jdogo.format-mode=typed").run(ctx -> {
            assertThat(ctx).hasSingleBean(JDogoMapper.class);
            JDogoProperties props = ctx.getBean(JDogoProperties.class);
            assertThat(props.getMaxDepth()).isEqualTo(12);
            assertThat(props.getFormatMode()).isEqualTo(FormatMode.TYPED);
        });
    }

    @Test
    void appendsConverterAfterTheDefaults() {
        web.run(ctx -> {
            List<HttpMessageConverter<?>> converters = new ArrayList<>(List.of(new StringHttpMessageConverter()));
            ctx.getBeansOfType(WebMvcConfigurer.class).values().forEach(c -> c.extendMessageConverters(converters));
            assertThat(converters).hasSize(2);
            assertThat(converters.get(1)).isInstanceOf(JDogoHttpMessageConverter.class);
        });
    }

    @Test
    void timeDeltasPropertyReachesTheConverter() {
        web.withPropertyValues("jdogo.time-deltas=true").run(ctx -> {
            List<HttpMessageConverter<?>> converters = new ArrayList<>();
            ctx.getBeansOfType(WebMvcConfigurer.class).values().forEach(c -> c.extendMessageConverters(converters));
            assertThat(((JDogoHttpMessageConverter) converters.get(0)).isTimeDeltas()).isTrue();
        });
        web.run(ctx -> {
            List<HttpMessageConverter<?>> converters = new ArrayList<>();
            ctx.getBeansOfType(WebMvcConfigurer.class).values().forEach(c -> c.extendMessageConverters(converters));
            assertThat(((JDogoHttpMessageConverter) converters.get(0)).isTimeDeltas()).isFalse();
        });
    }

    @Test
    void converterCanBeTurnedOff() {
        web.withPropertyValues("jdogo.http.enabled=false")
                .run(ctx -> assertThat(ctx).doesNotHaveBean(WebMvcConfigurer.class));
    }

    @Test
    void noWebConfigurationOutsideAWebApplication() {
        new ApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(JDogoAutoConfiguration.class))
                .run(ctx -> {
                    assertThat(ctx).hasSingleBean(JDogoMapper.class);
                    assertThat(ctx).doesNotHaveBean(WebMvcConfigurer.class);
                });
    }

    @Test
    void userMapperWins() {
        JDogoMapper mine = new JDogoAutoConfiguration().jdogoMapper();
        web.withBean(JDogoMapper.class, () -> mine)
                .run(ctx -> assertThat(ctx.getBean(JDogoMapper.class)).isSameAs(mine));
    }

    @Test
    void mediaTypes() {
        JDogoHttpMessageConverter c = new JDogoHttpMessageConverter();
        assertThat(c.isSupportedMediaType("application/jdogo")).isTrue();
        assertThat(c.isSupportedMediaType("application/x-jdogo; charset=utf-8")).isTrue();
        assertThat(c.isSupportedMediaType("application/json")).isFalse();
        assertThat(c.isSupportedMediaType("*/*")).isFalse();
    }

    public record Payload(String text, int code) {}

    @Test
    void speaksTheSameDocumentsAsThePythonAndTypeScriptMiddleware() throws Exception {
        JDogoHttpMessageConverter c = new JDogoHttpMessageConverter(new JDogoAutoConfiguration().jdogoMapper());
        java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
        c.write(java.util.List.of(new Payload("hi", 5), new Payload("yo", 6)), "application/jdogo", out);
        String written = out.toString(java.nio.charset.StandardCharsets.UTF_8);
        assertThat(com.jdogo.core.doc.DocCodec.decode(written))
                .isEqualTo(java.util.List.of(java.util.Map.of("text", "hi", "code", 5), java.util.Map.of("text", "yo", "code", 6)));

        // What jdogo.dumps({"text": "hi", "code": 5}) writes in Python
        Payload read = c.read(Payload.class, new java.io.ByteArrayInputStream("@=text,code\nhi,5".getBytes()));
        assertThat(read).isEqualTo(new Payload("hi", 5));
    }
}
