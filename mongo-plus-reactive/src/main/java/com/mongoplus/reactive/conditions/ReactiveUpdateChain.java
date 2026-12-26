package com.mongoplus.reactive.conditions;

import com.mongoplus.conditions.update.UpdateChainWrapper;
import com.mongoplus.reactive.mapper.ReactiveMongoMapper;
import reactor.core.publisher.Mono;

import java.util.Objects;

/** 绑定单个 Mapper 的更新、删除构造器。 */
public final class ReactiveUpdateChain<T> extends UpdateChainWrapper<T, ReactiveUpdateChain<T>> {

    private final ReactiveMongoMapper<T> mapper;

    public ReactiveUpdateChain(ReactiveMongoMapper<T> mapper) {
        this.mapper = Objects.requireNonNull(mapper, "mapper");
    }

    public Mono<Boolean> update() {
        return mapper.update(this);
    }

    public Mono<Boolean> updateOne() {
        return mapper.updateOne(this);
    }

    public Mono<Boolean> remove() {
        return mapper.remove(this);
    }
}
