package com.mongoplus.reactive.conditions;

import com.mongoplus.aggregate.LambdaAggregateWrapper;
import com.mongoplus.reactive.mapper.ReactiveMongoMapper;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import java.util.Objects;

/** 绑定 Mapper 的只读聚合管道。 */
public final class ReactiveAggregateChain<T> extends LambdaAggregateWrapper<ReactiveAggregateChain<T>> {

    private final ReactiveMongoMapper<T> mapper;

    public ReactiveAggregateChain(ReactiveMongoMapper<T> mapper) {
        this.mapper = Objects.requireNonNull(mapper, "mapper");
    }

    public Flux<T> list() {
        return mapper.list(this);
    }

    public <R> Flux<R> list(Class<R> resultType) {
        return mapper.list(this, resultType);
    }

    public Mono<T> one() {
        return mapper.one(this);
    }

    public <R> Mono<R> one(Class<R> resultType) {
        return mapper.one(this, resultType);
    }
}
