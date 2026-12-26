package com.mongoplus.reactive.mapper;

import com.mongodb.client.model.DeleteOptions;
import com.mongodb.client.model.InsertManyOptions;
import com.mongodb.client.model.InsertOneOptions;
import com.mongodb.client.model.ReplaceOptions;
import com.mongodb.client.model.UpdateOptions;
import com.mongodb.client.result.UpdateResult;
import com.mongoplus.aggregate.Aggregate;
import com.mongoplus.conditions.Wrapper;
import com.mongoplus.conditions.query.QueryWrapper;
import com.mongoplus.conditions.update.UpdateChainWrapper;
import com.mongoplus.model.PageParam;
import com.mongoplus.model.PageResult;
import com.mongoplus.reactive.conditions.ReactiveAggregateChain;
import com.mongoplus.reactive.conditions.ReactiveQueryChain;
import com.mongoplus.reactive.conditions.ReactiveUpdateChain;
import com.mongoplus.support.SFunction;
import org.reactivestreams.Publisher;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import java.util.Collection;

/**
 * 绑定实体的响应式操作。每次订阅都会执行一次数据库操作；订阅完成前不要修改参数或复用可变 Wrapper。
 * 多条结果逐条发出，单条查询没有匹配项时返回空 Mono。空条件 Wrapper 表示整个可见集合。
 *
 * @param <T> 集合对应的实体类型
 */
public interface ReactiveMongoMapper<T> {

    Class<T> getEntityClass();

    default ReactiveQueryChain<T> lambdaQuery() {
        return new ReactiveQueryChain<>(this);
    }

    default ReactiveUpdateChain<T> lambdaUpdate() {
        return new ReactiveUpdateChain<>(this);
    }

    default ReactiveAggregateChain<T> lambdaAggregate() {
        return new ReactiveAggregateChain<>(this);
    }

    default Flux<T> list() {
        return list(new QueryWrapper<>());
    }

    default Flux<T> list(Wrapper<T> query) {
        return list(query, getEntityClass());
    }

    default <R> Flux<R> list(Wrapper<T> query, Class<R> resultType) {
        return find(query, resultType, 0, 0, 0);
    }

    /** skip、limit、batchSize 均非负，0 分别表示不跳过、不限总数、由驱动选择批次大小。 */
    <R> Flux<R> find(Wrapper<T> query, Class<R> resultType, int skip, int limit, int batchSize);

    default Mono<T> one(Wrapper<T> query) {
        return one(query, getEntityClass());
    }

    default <R> Mono<R> one(Wrapper<T> query, Class<R> resultType) {
        return find(query, resultType, 0, 1, 0).next();
    }

    Mono<T> getById(Object id);

    Flux<T> listByIds(Collection<?> ids);

    default Mono<Long> count() {
        return count(new QueryWrapper<>());
    }

    Mono<Long> count(Wrapper<T> query);

    Mono<Boolean> exists(Wrapper<T> query);

    <R> Flux<R> distinct(String field, Wrapper<T> query, Class<R> resultType);

    default <R> Flux<R> distinct(SFunction<T, ?> field, Wrapper<T> query, Class<R> resultType) {
        return distinct(field.getFieldNameLine(), query, resultType);
    }

    default <R> Flux<R> distinct(SFunction<T, ?> field, Class<R> resultType) {
        return distinct(field, new QueryWrapper<>(), resultType);
    }

    default Mono<PageResult<T>> page(int pageNum, int pageSize) {
        return page(new QueryWrapper<>(), pageNum, pageSize);
    }

    default Mono<PageResult<T>> page(Wrapper<T> query, int pageNum, int pageSize) {
        return page(query, pageNum, pageSize, getEntityClass());
    }

    default Mono<PageResult<T>> page(Wrapper<T> query, PageParam page) {
        return Mono.defer(() -> page(query, page.getPageNum(), page.getPageSize()));
    }

    /** 从第 1 页开始，先计数再取当前页，避免同一事务会话并行执行。 */
    <R> Mono<PageResult<R>> page(Wrapper<T> query, int pageNum, int pageSize, Class<R> resultType);

    default Flux<T> list(Aggregate<?> aggregate) {
        return list(aggregate, getEntityClass());
    }

    /** 执行只读聚合，结果可以映射到其他类型或 Document。 */
    <R> Flux<R> list(Aggregate<?> aggregate, Class<R> resultType);

    default Mono<T> one(Aggregate<?> aggregate) {
        return list(aggregate).next();
    }

    default <R> Mono<R> one(Aggregate<?> aggregate, Class<R> resultType) {
        return list(aggregate, resultType).next();
    }

    default Mono<Boolean> save(T entity) {
        return save(entity, new InsertOneOptions());
    }

    /** 有写入确认时返回 true，数据库错误通过 onError 传递。 */
    Mono<Boolean> save(T entity, InsertOneOptions options);

    default Mono<Boolean> saveBatch(Collection<? extends T> entities) {
        return saveBatch(entities, new InsertManyOptions());
    }

    Mono<Boolean> saveBatch(Collection<? extends T> entities, InsertManyOptions options);

    /**
     * 按给定大小分批、串行插入上游元素，返回已确认写入的文档数。空流返回 0。
     * 不自动开启事务，后续批次失败不会撤销已完成的写入。需要原子性时请在外部包裹事务。
     */
    default Mono<Long> saveBatch(Publisher<? extends T> source, int batchSize) {
        return Mono.defer(() -> {
            if (batchSize <= 0) {
                return Mono.error(new IllegalArgumentException("批次大小必须为正数"));
            }
            return Flux.from(source).buffer(batchSize)
                    .concatMap(batch -> saveBatch(batch).map(acknowledged -> {
                        if (!acknowledged) {
                            throw new IllegalStateException("分批写入需要有确认的写关注");
                        }
                        return (long) batch.size();
                    }), 1)
                    .reduce(0L, Math::addExact);
        });
    }

    default Mono<Boolean> updateById(T entity) {
        return updateById(entity, new UpdateOptions());
    }

    /** 以 _id 更新实体可写字段，实际有修改或生成 upsert 文档时返回 true。 */
    Mono<Boolean> updateById(T entity, UpdateOptions options);

    default Mono<Boolean> update(UpdateChainWrapper<T, ?> update) {
        return update(update, new UpdateOptions());
    }

    default Mono<Boolean> update(UpdateChainWrapper<T, ?> update, UpdateOptions options) {
        return updateMany(update, options).map(ReactiveMongoMapper::changed);
    }

    default Mono<Boolean> updateOne(UpdateChainWrapper<T, ?> update) {
        return updateOne(update, new UpdateOptions());
    }

    default Mono<Boolean> updateOne(UpdateChainWrapper<T, ?> update, UpdateOptions options) {
        return updateFirst(update, options).map(ReactiveMongoMapper::changed);
    }

    /** 获取单条更新的驱动结果，包括匹配数、修改数和 upsert ID。 */
    Mono<UpdateResult> updateFirst(UpdateChainWrapper<T, ?> update, UpdateOptions options);

    /** 获取多条更新的驱动结果。 */
    Mono<UpdateResult> updateMany(UpdateChainWrapper<T, ?> update, UpdateOptions options);

    static boolean changed(UpdateResult result) {
        return result.wasAcknowledged() && (result.getModifiedCount() > 0 || result.getUpsertedId() != null);
    }

    default Mono<Boolean> replace(Wrapper<T> query, T replacement) {
        return replace(query, replacement, new ReplaceOptions());
    }

    Mono<Boolean> replace(Wrapper<T> query, T replacement, ReplaceOptions options);

    default Mono<Boolean> removeById(Object id) {
        return removeById(id, new DeleteOptions());
    }

    Mono<Boolean> removeById(Object id, DeleteOptions options);

    default Mono<Boolean> remove(Wrapper<T> query) {
        return remove(query, new DeleteOptions());
    }

    default Mono<Boolean> remove(Wrapper<T> query, DeleteOptions options) {
        return removeCount(query, options).map(count -> count > 0);
    }

    /** 返回删除条数。带 @CollectionLogic 的实体返回实际标记的条数。 */
    Mono<Long> removeCount(Wrapper<T> query, DeleteOptions options);
}
