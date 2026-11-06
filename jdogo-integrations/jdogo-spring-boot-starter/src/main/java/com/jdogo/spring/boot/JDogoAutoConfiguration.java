package com.jdogo.spring.boot;

import com.jdogo.api.JDogoMapper;
import com.jdogo.core.mapper.JDogoCoreMapper;

public class JDogoAutoConfiguration {

    private final JDogoProperties properties;

    public JDogoAutoConfiguration() {
        this(new JDogoProperties());
    }

    public JDogoAutoConfiguration(JDogoProperties properties) {
        this.properties = properties != null ? properties : new JDogoProperties();
    }

    public JDogoMapper jdogoMapper() {
        return JDogoCoreMapper.create(properties.toConfig());
    }

    public JDogoHttpMessageConverter jdogoHttpMessageConverter(JDogoMapper mapper) {
        return new JDogoHttpMessageConverter(mapper);
    }
}
