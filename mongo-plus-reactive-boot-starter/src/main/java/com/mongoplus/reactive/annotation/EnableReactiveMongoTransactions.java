package com.mongoplus.reactive.annotation;

import com.mongoplus.reactive.transaction.ReactiveMongoTransactionConfiguration;
import org.springframework.context.annotation.Import;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * 在 Spring 配置类上显式启用 {@link ReactiveMongoTransactional} 方法代理。
 * 使用容器中的 ReactiveMongoPlus，独立于 Spring 的事务管理器和同步 MongoPlus 事务。
 */
@Target(ElementType.TYPE)
@Retention(RetentionPolicy.RUNTIME)
@Documented
@Import(ReactiveMongoTransactionConfiguration.class)
public @interface EnableReactiveMongoTransactions {
}
