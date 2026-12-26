package com.mongoplus.reactive;

import com.mongoplus.reactive.connection.ReactiveMongoClientFactory;
import com.mongoplus.reactive.interceptor.ReactiveInterceptor;
import com.mongoplus.reactive.mapper.DefaultReactiveMongoMapper;
import com.mongoplus.reactive.mapper.ReactiveMapperProxy;
import com.mongoplus.reactive.mapper.ReactiveMongoMapper;
import com.mongoplus.reactive.mapping.ReactiveEntityMapper;
import org.reactivestreams.Publisher;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Objects;

/**
 * 响应式入口。实例可复用，路由和事务状态仅在每次订阅的 Reactor Context 内生效。
 * 关闭此入口会关闭对应工厂，工厂只负责释放它自己创建的客户端。
 */
public final class ReactiveMongoPlus implements AutoCloseable {

    private final ReactiveMongoClientFactory factory;
    private final ReactiveEntityMapper mapping;
    private final List<ReactiveInterceptor> interceptors;

    public ReactiveMongoPlus(ReactiveMongoClientFactory factory) {
        this(factory, new ReactiveEntityMapper(), Collections.emptyList());
    }

    public ReactiveMongoPlus(ReactiveMongoClientFactory factory, ReactiveEntityMapper mapping,
                             List<ReactiveInterceptor> interceptors) {
        this.factory = Objects.requireNonNull(factory, "factory");
        this.mapping = Objects.requireNonNull(mapping, "mapping");
        List<ReactiveInterceptor> copy = new ArrayList<>(interceptors);
        copy.forEach(interceptor -> Objects.requireNonNull(interceptor, "interceptor"));
        this.interceptors = Collections.unmodifiableList(copy);
    }

    public static ReactiveMongoPlus create(String uri, String database) {
        return new ReactiveMongoPlus(ReactiveMongoClientFactory.create(uri, database));
    }

    /** 使用实体映射指定的集合名。 */
    public <T> ReactiveMongoMapper<T> mapper(Class<T> entityClass) {
        return mapper(entityClass, mapping.collectionName(entityClass));
    }

    /** 显式指定集合名，可用于 Document。 */
    public <T> ReactiveMongoMapper<T> mapper(Class<T> entityClass, String collectionName) {
        return new DefaultReactiveMongoMapper<>(factory, mapping, interceptors, entityClass, collectionName);
    }

    /** 绑定继承 ReactiveMongoMapper 的用户接口，支持 default 方法。 */
    public <M extends ReactiveMongoMapper<?>> M getMapper(Class<M> mapperInterface) {
        return ReactiveMapperProxy.create(mapperInterface, this);
    }

    public <T> Flux<T> withDataSource(String name, Publisher<T> work) {
        return factory.withDataSource(name, work);
    }

    public <T> Mono<T> withDataSource(String name, Mono<T> work) {
        return factory.withDataSource(name, work);
    }

    /** 事务内的多项操作须串行执行。取消订阅会触发回滚。 */
    public <T> Flux<T> inTransaction(Publisher<T> work) {
        return factory.inTransaction(work);
    }

    /** 事务成功提交后才向下游交付单个结果。 */
    public <T> Mono<T> inTransaction(Mono<T> work) {
        return factory.inTransaction(work);
    }

    @Override
    public void close() {
        factory.close();
    }
}
