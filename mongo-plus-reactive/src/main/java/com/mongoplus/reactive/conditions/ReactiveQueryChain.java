package com.mongoplus.reactive.conditions;

import com.mongoplus.conditions.query.QueryChainWrapper;
import com.mongoplus.model.PageResult;
import com.mongoplus.reactive.mapper.ReactiveMongoMapper;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import java.util.Objects;

/** 绑定单个 Mapper 的查询构造器。为每个查询新建实例。 */
public final class ReactiveQueryChain<T> extends QueryChainWrapper<T, ReactiveQueryChain<T>> {

    private final ReactiveMongoMapper<T> mapper;

    public ReactiveQueryChain(ReactiveMongoMapper<T> mapper) {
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

    public Mono<Long> count() {
        return mapper.count(this);
    }

    public Mono<Boolean> exists() {
        return mapper.exists(this);
    }

    public Mono<PageResult<T>> page(int pageNum, int pageSize) {
        return mapper.page(this, pageNum, pageSize);
    }
}
