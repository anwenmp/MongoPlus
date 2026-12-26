package com.mongoplus.reactive.mapper;

import com.mongodb.BasicDBObject;
import com.mongodb.client.model.CountOptions;
import com.mongodb.client.model.DeleteOptions;
import com.mongodb.client.model.Filters;
import com.mongodb.client.model.InsertManyOptions;
import com.mongodb.client.model.InsertOneOptions;
import com.mongodb.client.model.ReplaceOptions;
import com.mongodb.client.model.UpdateOptions;
import com.mongodb.client.result.InsertManyResult;
import com.mongodb.client.result.InsertOneResult;
import com.mongodb.client.result.UpdateResult;
import com.mongodb.reactivestreams.client.FindPublisher;
import com.mongodb.reactivestreams.client.MongoDatabase;
import com.mongoplus.aggregate.Aggregate;
import com.mongoplus.conditions.Wrapper;
import com.mongoplus.conditions.update.UpdateChainWrapper;
import com.mongoplus.model.BaseConditionResult;
import com.mongoplus.model.LogicDeleteResult;
import com.mongoplus.model.MutablePair;
import com.mongoplus.model.PageResult;
import com.mongoplus.reactive.connection.ReactiveMongoClientFactory;
import com.mongoplus.reactive.interceptor.ReactiveInterceptor;
import com.mongoplus.reactive.interceptor.ReactiveOperation;
import com.mongoplus.reactive.interceptor.ReactiveOperation.Kind;
import com.mongoplus.reactive.mapping.ReactiveEntityMapper;
import com.mongoplus.reactive.mapping.ReactiveEntityPolicy;
import org.bson.Document;
import org.bson.conversions.Bson;
import org.reactivestreams.Publisher;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.List;
import java.util.Objects;
import java.util.function.Function;

/**
 * 无状态的响应式 Mapper。每次订阅创建自己的执行上下文、BSON 和驱动发布者。
 * 查询结果通过 map 逐条映射，只有分页操作会收集一页数据。
 */
public final class DefaultReactiveMongoMapper<T> implements ReactiveMongoMapper<T> {

    private final ReactiveMongoClientFactory factory;
    private final ReactiveEntityMapper mapping;
    private final List<ReactiveInterceptor> interceptors;
    private final Class<T> type;
    private final String collection;
    private final String database;
    private final String source;
    private final ReactiveEntityPolicy policy;

    public DefaultReactiveMongoMapper(ReactiveMongoClientFactory factory, ReactiveEntityMapper mapping,
                                      List<ReactiveInterceptor> interceptors, Class<T> type, String collection) {
        this.factory = Objects.requireNonNull(factory, "factory");
        this.mapping = Objects.requireNonNull(mapping, "mapping");
        this.interceptors = Collections.unmodifiableList(new ArrayList<>(interceptors));
        this.type = Objects.requireNonNull(type, "type");
        if (collection == null || collection.trim().isEmpty()) {
            throw new IllegalArgumentException("集合名不能为空");
        }
        this.collection = collection;
        this.database = mapping.databaseName(type);
        this.source = mapping.dataSourceName(type);
        this.policy = new ReactiveEntityPolicy(type, mapping);
    }

    @Override
    public Class<T> getEntityClass() {
        return type;
    }

    private <R> Flux<R> execute(Kind kind, Function<ReactiveStatement, ? extends Publisher<R>> work) {
        Flux<R> result = Flux.deferContextual(context -> factory.execute(connection -> {
            MongoDatabase db = database == null ? connection.getDatabase() : connection.getDatabase(database);
            ReactiveOperation op = new ReactiveOperation(kind, type, connection.getDataSource(), db.getName(), collection);
            LogicDeleteResult logic = policy.getLogic();
            for (ReactiveInterceptor interceptor : interceptors) {
                interceptor.before(op, context);
            }
            if (op.getRequiredFields().containsKey(policy.getVersionField())
                    || logic != null && op.getRequiredFields().containsKey(logic.getColumn())) {
                throw new IllegalArgumentException("隔离字段不能用作版本或逻辑删除字段");
            }
            if (logic != null) {
                op.requireField(logic.getColumn(), logic.getLogicNotDeleteValue());
            }
            return work.apply(new ReactiveStatement(db.getCollection(collection), connection.getSession(), op));
        }));
        return source == null ? result : factory.withDataSource(source, result);
    }

    @Override
    public <R> Flux<R> find(Wrapper<T> query, Class<R> resultType, int skip, int limit, int batchSize) {
        return execute(Kind.FIND, statement -> {
            if (skip < 0 || limit < 0 || batchSize < 0) {
                throw new IllegalArgumentException("skip、limit 和 batchSize 不能为负数");
            }
            BaseConditionResult condition = query.buildCondition();
            FindPublisher<Document> find = statement.find(condition.getCondition());
            if (!condition.getProjection().isEmpty()) {
                find.projection(condition.getProjection());
            }
            if (!condition.getSort().isEmpty()) {
                find.sort(condition.getSort());
            }
            if (skip > 0) {
                find.skip(skip);
            }
            if (limit > 0) {
                find.limit(limit);
            }
            if (batchSize > 0) {
                find.batchSize(batchSize);
            }
            return find;
        }).map(document -> mapping.read(document, resultType));
    }

    @Override
    public Mono<T> getById(Object id) {
        return execute(Kind.FIND, statement -> statement.find(idFilter(id)).limit(1))
                .map(document -> mapping.read(document, type)).singleOrEmpty();
    }

    private Bson idFilter(Object id) {
        Object value = mapping.idValue(type, Objects.requireNonNull(id, "id"));
        return new Document("_id", new Document("$eq", value));
    }

    @Override
    public Flux<T> listByIds(Collection<?> ids) {
        return execute(Kind.FIND, statement -> {
            List<Object> converted = new ArrayList<>(ids.size());
            for (Object id : ids) {
                converted.add(mapping.idValue(type, Objects.requireNonNull(id, "id")));
            }
            return statement.find(Filters.in("_id", converted));
        }).map(document -> mapping.read(document, type));
    }

    @Override
    public Mono<Long> count(Wrapper<T> query) {
        return execute(Kind.COUNT, statement ->
                statement.count(query.buildCondition().getCondition(), new CountOptions())).single();
    }

    @Override
    public Mono<Boolean> exists(Wrapper<T> query) {
        return execute(Kind.COUNT, statement ->
                statement.count(query.buildCondition().getCondition(), new CountOptions().limit(1)))
                .single().map(count -> count > 0);
    }

    @Override
    public <R> Flux<R> distinct(String field, Wrapper<T> query, Class<R> resultType) {
        return execute(Kind.DISTINCT, statement ->
                statement.distinct(field, query.buildCondition().getCondition(), resultType));
    }

    @Override
    public <R> Mono<PageResult<R>> page(Wrapper<T> query, int pageNum, int pageSize, Class<R> resultType) {
        return Mono.defer(() -> {
            if (pageNum <= 0 || pageSize <= 0) {
                throw new IllegalArgumentException("页码和每页大小必须为正数");
            }
            int skip = Math.multiplyExact(pageNum - 1, pageSize);
            return count(query).flatMap(total -> {
                long pages = total == 0 ? 0 : (total - 1) / pageSize + 1;
                if (skip >= total) {
                    return Mono.just(new PageResult<>(pageNum, pageSize, total, pages, Collections.emptyList()));
                }
                return find(query, resultType, skip, pageSize, 0).collectList()
                        .map(rows -> new PageResult<>(pageNum, pageSize, total, pages, rows));
            });
        });
    }

    @Override
    public <R> Flux<R> list(Aggregate<?> aggregate, Class<R> resultType) {
        return execute(Kind.AGGREGATE, statement -> statement.aggregate(aggregate))
                .map(document -> mapping.read(document, resultType));
    }

    private Document insertDocument(T entity) {
        Document result = mapping.writeForInsert(entity);
        policy.prepareInsert(entity, result);
        return result;
    }

    @Override
    public Mono<Boolean> save(T entity, InsertOneOptions options) {
        return execute(Kind.INSERT, statement -> statement.insert(insertDocument(entity), options))
                .single().map(InsertOneResult::wasAcknowledged);
    }

    @Override
    public Mono<Boolean> saveBatch(Collection<? extends T> entities, InsertManyOptions options) {
        return execute(Kind.INSERT, statement -> {
            if (entities.isEmpty()) {
                throw new IllegalArgumentException("批量插入至少需要一个实体");
            }
            List<Document> documents = new ArrayList<>(entities.size());
            entities.forEach(entity -> documents.add(insertDocument(entity)));
            return statement.insertMany(documents, options);
        }).single().map(InsertManyResult::wasAcknowledged);
    }

    @Override
    public Mono<Boolean> updateById(T entity, UpdateOptions options) {
        return execute(Kind.UPDATE, statement -> {
            Bson filter = idFilter(mapping.getId(entity));
            Document fields = mapping.write(entity);
            fields.remove("_id");
            WriteGuard.strip(fields, statement.operation());
            Number next = policy.nextVersion(entity);
            if (next != null) {
                rejectVersionUpsert(options.isUpsert());
                String version = policy.getVersionField();
                filter = Filters.and(filter, Filters.eq(version, fields.get(version)));
                fields.put(version, next);
            }
            if (fields.isEmpty()) {
                throw new IllegalArgumentException("没有可更新的实体字段");
            }
            return Mono.from(statement.update(filter, new Document("$set", fields), options, true))
                    .map(result -> afterWrite(result, entity, next));
        }).single();
    }

    private static void rejectVersionUpsert(boolean upsert) {
        if (upsert) {
            throw new UnsupportedOperationException("带版本的实体不支持 upsert");
        }
    }

    private boolean afterWrite(UpdateResult result, T entity, Number next) {
        boolean changed = ReactiveMongoMapper.changed(result);
        if (changed && next != null) {
            policy.setVersion(entity, next);
        }
        return changed;
    }

    @Override
    public Mono<UpdateResult> updateFirst(UpdateChainWrapper<T, ?> update, UpdateOptions options) {
        return update(update, options, true);
    }

    @Override
    public Mono<UpdateResult> updateMany(UpdateChainWrapper<T, ?> update, UpdateOptions options) {
        return update(update, options, false);
    }

    private Mono<UpdateResult> update(UpdateChainWrapper<T, ?> update, UpdateOptions options, boolean one) {
        return execute(Kind.UPDATE, statement -> {
            if (policy.getVersionField() != null) {
                throw new UnsupportedOperationException("带版本的实体请使用 updateById 或 replace");
            }
            MutablePair<BasicDBObject, BasicDBObject> pair = update.buildUpdateCondition();
            Document changes = mapping.write(new Document(pair.getRight()));
            return statement.update(pair.getLeft(), changes, options, one);
        }).single();
    }

    @Override
    public Mono<Boolean> replace(Wrapper<T> query, T replacement, ReplaceOptions options) {
        return execute(Kind.REPLACE, statement -> {
            Bson filter = query.buildCondition().getCondition();
            Document document = mapping.write(replacement);
            Number next = policy.nextVersion(replacement);
            if (next != null) {
                rejectVersionUpsert(options.isUpsert());
                String version = policy.getVersionField();
                filter = Filters.and(filter, Filters.eq(version, document.get(version)));
                document.put(version, next);
            }
            return Mono.from(statement.replace(filter, document, options))
                    .map(result -> afterWrite(result, replacement, next));
        }).single();
    }

    @Override
    public Mono<Boolean> removeById(Object id, DeleteOptions options) {
        return execute(Kind.DELETE, statement -> statement.remove(idFilter(id), options, true, policy.getLogic()))
                .single().map(count -> count > 0);
    }

    @Override
    public Mono<Long> removeCount(Wrapper<T> query, DeleteOptions options) {
        return execute(Kind.DELETE, statement ->
                statement.remove(query.buildCondition().getCondition(), options, false, policy.getLogic())).single();
    }
}
