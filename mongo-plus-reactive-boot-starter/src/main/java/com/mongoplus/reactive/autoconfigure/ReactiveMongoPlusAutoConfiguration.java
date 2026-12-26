package com.mongoplus.reactive.autoconfigure;

import com.mongodb.reactivestreams.client.MongoClient;
import com.mongodb.reactivestreams.client.MongoClients;
import com.mongoplus.reactive.ReactiveMongoPlus;
import com.mongoplus.reactive.connection.ReactiveMongoClientFactory;
import com.mongoplus.reactive.interceptor.ReactiveInterceptor;
import com.mongoplus.reactive.mapping.ReactiveEntityMapper;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.AnyNestedCondition;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Conditional;

/**
 * 按需装配响应式 MongoPlus。应用提供的客户端由应用管理，使用连接串创建的客户端由 Spring 负责关闭。
 */
@AutoConfiguration(beforeName = {
        "org.springframework.boot.autoconfigure.mongo.MongoReactiveAutoConfiguration",
        "org.springframework.boot.mongodb.autoconfigure.MongoReactiveAutoConfiguration"
})
@ConditionalOnClass({MongoClient.class, ReactiveMongoPlus.class})
@ConditionalOnProperty(prefix = ReactiveMongoPlusProperties.PREFIX, name = "enabled",
        havingValue = "true", matchIfMissing = true)
@ConditionalOnMissingBean(ReactiveMongoPlus.class)
@Conditional(ReactiveMongoPlusAutoConfiguration.HasConnection.class)
@EnableConfigurationProperties(ReactiveMongoPlusProperties.class)
public class ReactiveMongoPlusAutoConfiguration {

    /**
     * 先声明响应式客户端 Bean，让 Boot 自带的客户端自动配置退让。
     */
    @Bean(destroyMethod = "close")
    @ConditionalOnProperty(prefix = ReactiveMongoPlusProperties.PREFIX, name = "uri")
    @ConditionalOnMissingBean({MongoClient.class, ReactiveMongoClientFactory.class})
    MongoClient mongoPlusReactiveClient(ReactiveMongoPlusProperties properties) {
        return MongoClients.create(properties.getUri());
    }

    @Bean
    @ConditionalOnMissingBean
    ReactiveMongoClientFactory reactiveMongoClientFactory(MongoClient client, ReactiveMongoPlusProperties properties) {
        return new ReactiveMongoClientFactory(client, properties.resolveDatabase());
    }

    @Bean
    @ConditionalOnMissingBean
    ReactiveEntityMapper reactiveEntityMapper() {
        return new ReactiveEntityMapper();
    }

    // 工厂的生命周期归工厂 Bean 自己，关闭门面会连带关闭应用提供的共享工厂。
    @Bean(destroyMethod = "")
    ReactiveMongoPlus reactiveMongoPlus(ReactiveMongoClientFactory factory, ReactiveEntityMapper mapper,
                                        ObjectProvider<ReactiveInterceptor> interceptors) {
        return new ReactiveMongoPlus(factory, mapper, interceptors.orderedStream().toList());
    }

    /** 仅有驱动或 Boot 的默认客户端时，不擅自选择数据库。 */
    static final class HasConnection extends AnyNestedCondition {

        HasConnection() {
            super(ConfigurationPhase.REGISTER_BEAN);
        }

        @ConditionalOnProperty(prefix = ReactiveMongoPlusProperties.PREFIX, name = "uri")
        static class HasUri {
        }

        @ConditionalOnProperty(prefix = ReactiveMongoPlusProperties.PREFIX, name = "database")
        static class HasDatabase {
        }

        @ConditionalOnBean(ReactiveMongoClientFactory.class)
        static class HasFactory {
        }
    }
}
