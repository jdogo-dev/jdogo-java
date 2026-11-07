package com.jdogo.jackson;

import com.fasterxml.jackson.core.Version;
import com.fasterxml.jackson.databind.module.SimpleModule;

/**
 * Jackson module registering JDogo format capabilities.
 */
public class JDogoJacksonModule extends SimpleModule {

    public JDogoJacksonModule() {
        super("JDogoJacksonModule", new Version(2, 0, 0, null, "com.jdogo", "jdogo-jackson"));
    }

    public static JDogoJacksonModule create() {
        return new JDogoJacksonModule();
    }
}
