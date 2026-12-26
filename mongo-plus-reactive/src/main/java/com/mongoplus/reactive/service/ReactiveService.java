package com.mongoplus.reactive.service;

import com.mongoplus.aggregate.Aggregate;
import com.mongoplus.conditions.Wrapper;
import com.mongoplus.conditions.update.UpdateChainWrapper;
import com.mongoplus.model.PageResult;
import com.mongoplus.reactive.conditions.ReactiveAggregateChain;
import com.mongoplus.reactive.conditions.ReactiveQueryChain;
import com.mongoplus.reactive.conditions.ReactiveUpdateChain;
import com.mongoplus.reactive.mapper.ReactiveMongoMapper;
import org.reactivestreams.Publisher;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import java.util.Collection;
import java.util.Objects;

/**
 * 可直接构造或由业务服务继承的响应式服务。通过构造器传入对应 Mapper，
 * 保留原来的路由、事务和拦截器。驱动选项等高级操作可通过 getMapper() 访问。
 */
public class ReactiveService<T> {

    private final ReactiveMongoMapper<T> mapper;

    public ReactiveService(ReactiveMongoMapper<T> mapper) {
        this.mapper = Objects.requireNonNull(mapper, "mapper");
    }

    public ReactiveMongoMapper<T> getMapper() {
        return mapper;
    }

    public ReactiveQueryChain<T> lambdaQuery() {
        return mapper.lambdaQuery();
    }

    public ReactiveUpdateChain<T> lambdaUpdate() {
        return mapper.lambdaUpdate();
    }

    public ReactiveAggregateChain<T> lambdaAggregate() {
        return mapper.lambdaAggregate();
    }

    public Flux<T> list() {
        return mapper.list();
    }

    public Flux<T> list(Wrapper<T> query) {
        return mapper.list(query);
    }

    public <R> Flux<R> list(Aggregate<?> aggregate, Class<R> resultType) {
        return mapper.list(aggregate, resultType);
    }

    public Mono<T> getById(Object id) {
        return mapper.getById(id);
    }

    public Mono<T> one(Wrapper<T> query) {
        return mapper.one(query);
    }

    public Mono<Long> count() {
        return mapper.count();
    }

    public Mono<Long> count(Wrapper<T> query) {
        return mapper.count(query);
    }

    public Mono<Boolean> exists(Wrapper<T> query) {
        return mapper.exists(query);
    }

    public Mono<PageResult<T>> page(Wrapper<T> query, int pageNum, int pageSize) {
        return mapper.page(query, pageNum, pageSize);
    }

    public Mono<Boolean> save(T entity) {
        return mapper.save(entity);
    }

    public Mono<Boolean> saveBatch(Collection<? extends T> entities) {
        return mapper.saveBatch(entities);
    }

    public Mono<Long> saveBatch(Publisher<? extends T> source, int batchSize) {
        return mapper.saveBatch(source, batchSize);
    }

    public Mono<Boolean> updateById(T entity) {
        return mapper.updateById(entity);
    }

    public Mono<Boolean> update(UpdateChainWrapper<T, ?> update) {
        return mapper.update(update);
    }

    public Mono<Boolean> removeById(Object id) {
        return mapper.removeById(id);
    }

    public Mono<Boolean> remove(Wrapper<T> query) {
        return mapper.remove(query);
    }
}
