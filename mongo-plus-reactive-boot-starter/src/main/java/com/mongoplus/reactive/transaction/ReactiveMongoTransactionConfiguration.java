package com.mongoplus.reactive.transaction;

import com.mongoplus.reactive.ReactiveMongoPlus;
import com.mongoplus.reactive.annotation.ReactiveMongoTransactional;
import org.aopalliance.intercept.MethodInterceptor;
import org.reactivestreams.Publisher;
import org.springframework.aop.Advisor;
import org.springframework.aop.ProxyMethodInvocation;
import org.springframework.aop.config.AopConfigUtils;
import org.springframework.aop.support.DefaultPointcutAdvisor;
import org.springframework.aop.support.annotation.AnnotationMatchingPointcut;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.config.BeanDefinition;
import org.springframework.beans.factory.support.BeanDefinitionRegistry;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.ImportBeanDefinitionRegistrar;
import org.springframework.context.annotation.Role;
import org.springframework.core.type.AnnotationMetadata;
import reactor.core.Exceptions;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

/** 仅由启用注解导入，复用容器的 Spring AOP 代理创建器。 */
@Import(ReactiveMongoTransactionConfiguration.Registrar.class)
public class ReactiveMongoTransactionConfiguration {

    static class Registrar implements ImportBeanDefinitionRegistrar {
        @Override
        public void registerBeanDefinitions(AnnotationMetadata metadata, BeanDefinitionRegistry registry) {
            AopConfigUtils.registerAutoProxyCreatorIfNecessary(registry);
        }
    }

    @Bean
    @Role(BeanDefinition.ROLE_INFRASTRUCTURE)
    static Advisor reactiveMongoTransactionAdvisor(ObjectProvider<ReactiveMongoPlus> mongo) {
        var pointcut = new AnnotationMatchingPointcut(null, ReactiveMongoTransactional.class, true);
        MethodInterceptor interceptor = invocation -> {
            var method = invocation.getMethod();
            var proxyInvocation = (ProxyMethodInvocation) invocation;
            if (method.getReturnType() == Mono.class) {
                return mongo.getObject().inTransaction(Mono.defer(() -> (Mono<?>) proceed(proxyInvocation)));
            }
            if (method.getReturnType() == Flux.class) {
                return mongo.getObject().inTransaction(Flux.defer(() -> proceed(proxyInvocation)));
            }
            throw new IllegalStateException("@ReactiveMongoTransactional requires a Mono or Flux return type: " + method);
        };
        return new DefaultPointcutAdvisor(pointcut, interceptor);
    }

    private static Publisher<?> proceed(ProxyMethodInvocation invocation) {
        try {
            // Spring 调用链维护当前拦截器下标，每次订阅都从事务拦截器之后重新执行。
            return (Publisher<?>) invocation.invocableClone().proceed();
        } catch (Throwable error) {
            Exceptions.throwIfFatal(error);
            return Mono.error(error);
        }
    }
}
