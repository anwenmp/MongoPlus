package com.mongoplus.reactive.annotation;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * 在每次订阅时调用服务方法并开启或加入当前响应式 MongoDB 事务。事务中的操作应串行执行。
 * 方法须声明返回 Mono 或 Flux。正常完成时提交，异常或提前取消时回滚。
 * 最外层 Mono 在提交成功后交付结果，Flux 逐个交付元素，正常完成才表示提交成功。
 * <p>需配置 {@link EnableReactiveMongoTransactions} 并通过 Spring 代理调用。
 * 建议标注在可代理的 public 方法上，同一对象内部的自调用不会经过代理。</p>
 */
@Target(ElementType.METHOD)
@Retention(RetentionPolicy.RUNTIME)
@Documented
public @interface ReactiveMongoTransactional {
}
