package com.jdogo.spring.boot;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.jdogo.api.JDogoMapper;
import com.jdogo.core.mapper.JDogoCoreMapper;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.converter.HttpMessageConverter;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

import java.util.List;

/**
 * Spring Boot auto-configuration for JDogo.
 *
 * <ul>
 *   <li>A {@link JDogoMapper} bean built from the {@code jdogo.*} properties (replace it by declaring your own).</li>
 *   <li>In a Spring MVC application, a {@link JDogoHttpMessageConverter} appended <em>after</em> the default
 *       converters: clients that send {@code Accept: application/jdogo} get JDogo, everyone else keeps JSON.
 *       Turn it off with {@code jdogo.http.enabled=false}.</li>
 * </ul>
 *
 * The no-Spring constructors are kept so the class can also be used by hand.
 */
@AutoConfiguration
@EnableConfigurationProperties(JDogoProperties.class)
public class JDogoAutoConfiguration {

    private final JDogoProperties properties;

    public JDogoAutoConfiguration() {
        this(new JDogoProperties());
    }

    public JDogoAutoConfiguration(JDogoProperties properties) {
        this.properties = properties != null ? properties : new JDogoProperties();
    }

    @Bean
    @ConditionalOnMissingBean
    public JDogoMapper jdogoMapper() {
        return JDogoCoreMapper.create(properties.toConfig());
    }

    /** Builds a converter; not a bean, so Spring Boot does not put it ahead of Jackson. */
    public JDogoHttpMessageConverter jdogoHttpMessageConverter(JDogoMapper mapper) {
        return new JDogoHttpMessageConverter(mapper);
    }

    @Configuration(proxyBeanMethods = false)
    @ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
    @ConditionalOnClass({WebMvcConfigurer.class, ObjectMapper.class})
    @ConditionalOnProperty(prefix = "jdogo.http", name = "enabled", havingValue = "true", matchIfMissing = true)
    static class JDogoWebMvcConfiguration {

        @Bean
        WebMvcConfigurer jdogoWebMvcConfigurer(JDogoMapper mapper, JDogoProperties properties,
                                               ObjectProvider<ObjectMapper> objectMapper) {
            return new WebMvcConfigurer() {
                @Override
                public void extendMessageConverters(List<HttpMessageConverter<?>> converters) {
                    ObjectMapper json = objectMapper.getIfAvailable(() -> new ObjectMapper().findAndRegisterModules());
                    JDogoHttpMessageConverter converter = new JDogoHttpMessageConverter(mapper, json, properties.toConfig());
                    converter.setTimeDeltas(properties.isTimeDeltas());
                    converters.add(converter);
                }
            };
        }
    }
}
