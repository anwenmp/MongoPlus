package com.mongoplus.regression;

import com.mongoplus.mapper.BaseMapper;
import org.noear.solon.Solon;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.context.ConfigurableApplicationContext;

interface Containers extends AutoCloseable {
    BaseMapper mapper();
    <T> T bean(Class<T> type);

    static Containers open() {
        return switch (System.getProperty("live.profile")) {
            case "boot3", "boot4" -> new Spring();
            case "solon" -> new Plugin();
            default -> throw new IllegalStateException("Missing live profile");
        };
    }

    class Spring implements Containers {
        private final ConfigurableApplicationContext context;
        public Spring() {
            context = SpringApplication.run(Application.class, "--spring.config.location=classpath:/application.yml",
                    "--spring.main.banner-mode=off", "--spring.main.web-application-type=none",
                    "--mongo-plus.configuration.auto-create-index=false",
                    "--mongo-plus.configuration.auto-create-time-series=false");
        }
        @EnableAutoConfiguration
        static class Application {}
        public BaseMapper mapper() { return bean(BaseMapper.class); }
        public <T> T bean(Class<T> type) { return context.getBean(type); }
        public void close() { context.close(); }
    }

    class Plugin implements Containers {
        public Plugin() {
            Solon.start(Plugin.class, new String[]{"--solon.config.add=classpath:application.yml"});
        }
        public BaseMapper mapper() { return bean(BaseMapper.class); }
        public <T> T bean(Class<T> type) { return Solon.context().getBean(type); }
        public void close() { Solon.stopBlock(false, 0); }
    }
}
