package com.mongoplus.reactive.mapper;

import com.mongodb.client.model.CountOptions;
import com.mongodb.client.model.DeleteOptions;
import com.mongodb.client.model.InsertManyOptions;
import com.mongodb.client.model.InsertOneOptions;
import com.mongodb.client.model.ReplaceOptions;
import com.mongodb.client.model.UpdateOptions;
import com.mongodb.client.model.Updates;
import com.mongodb.client.result.DeleteResult;
import com.mongodb.client.result.InsertManyResult;
import com.mongodb.client.result.InsertOneResult;
import com.mongodb.client.result.UpdateResult;
import com.mongodb.reactivestreams.client.AggregatePublisher;
import com.mongodb.reactivestreams.client.ClientSession;
import com.mongodb.reactivestreams.client.DistinctPublisher;
import com.mongodb.reactivestreams.client.FindPublisher;
import com.mongodb.reactivestreams.client.MongoCollection;
import com.mongoplus.aggregate.Aggregate;
import com.mongoplus.model.LogicDeleteResult;
import com.mongoplus.reactive.interceptor.ReactiveOperation;
import org.bson.BsonDocument;
import org.bson.Document;
import org.bson.conversions.Bson;
import org.reactivestreams.Publisher;
import reactor.core.publisher.Mono;

import java.util.List;

/** 单次订阅的驱动操作。事务内所有读写均使用同一响应式客户端创建的会话。 */
final class ReactiveStatement {

    private final MongoCollection<Document> collection;
    private final ClientSession session;
    private final ReactiveOperation operation;

    ReactiveStatement(MongoCollection<Document> collection, ClientSession session, ReactiveOperation operation) {
        this.collection = collection;
        this.session = session;
        this.operation = operation;
    }

    FindPublisher<Document> find(Bson query) {
        Bson filter = operation.filter(query);
        FindPublisher<Document> find = session == null ? collection.find(filter) : collection.find(session, filter);
        return operation.isRestricted() ? find.collation(WriteGuard.SIMPLE) : find;
    }

    Publisher<Long> count(Bson query, CountOptions options) {
        Bson filter = operation.filter(query);
        if (operation.isRestricted()) {
            options.collation(WriteGuard.SIMPLE);
        }
        return session == null ? collection.countDocuments(filter, options)
                : collection.countDocuments(session, filter, options);
    }

    <R> Publisher<R> distinct(String field, Bson query, Class<R> resultType) {
        Bson filter = operation.filter(query);
        DistinctPublisher<R> distinct = session == null ? collection.distinct(field, filter, resultType)
                : collection.distinct(session, field, filter, resultType);
        return operation.isRestricted() ? distinct.collation(WriteGuard.SIMPLE) : distinct;
    }

    Publisher<Document> aggregate(Aggregate<?> aggregate) {
        List<Bson> pipeline = ReactiveAggregate.pipeline(aggregate, operation, collection.getCodecRegistry());
        AggregatePublisher<Document> publisher = session == null ? collection.aggregate(pipeline)
                : collection.aggregate(session, pipeline);
        ReactiveAggregate.options(publisher, aggregate.getAggregateOptions(), operation.isRestricted());
        return operation.isRestricted() ? publisher.collation(WriteGuard.SIMPLE) : publisher;
    }

    Publisher<InsertOneResult> insert(Document document, InsertOneOptions options) {
        WriteGuard.fill(document, operation);
        return session == null ? collection.insertOne(document, options)
                : collection.insertOne(session, document, options);
    }

    Publisher<InsertManyResult> insertMany(List<Document> documents, InsertManyOptions options) {
        documents.forEach(doc -> WriteGuard.fill(doc, operation));
        return session == null ? collection.insertMany(documents, options)
                : collection.insertMany(session, documents, options);
    }

    Publisher<UpdateResult> replace(Bson query, Document document, ReplaceOptions options) {
        options = WriteGuard.scoped(operation, options, collection.getCodecRegistry());
        WriteGuard.fill(document, operation);
        Bson filter = operation.filter(query);
        return session == null ? collection.replaceOne(filter, document, options)
                : collection.replaceOne(session, filter, document, options);
    }

    Publisher<UpdateResult> update(Bson query, Document changes, UpdateOptions options, boolean one) {
        options = WriteGuard.scoped(operation, options, collection.getCodecRegistry());
        // 检查驱动实际编码的字段路径，包括自定义 BSON 中的 $rename 目标。
        BsonDocument encoded = changes.toBsonDocument(Document.class, collection.getCodecRegistry());
        WriteGuard.update(encoded, operation);
        return executeUpdate(operation.filter(query), encoded, options, one);
    }

    private Publisher<UpdateResult> executeUpdate(Bson filter, Bson changes, UpdateOptions options, boolean one) {
        if (one) {
            return session == null ? collection.updateOne(filter, changes, options)
                    : collection.updateOne(session, filter, changes, options);
        }
        return session == null ? collection.updateMany(filter, changes, options)
                : collection.updateMany(session, filter, changes, options);
    }

    Mono<Long> remove(Bson query, DeleteOptions options, boolean one, LogicDeleteResult logic) {
        options = WriteGuard.scoped(operation, options, collection.getCodecRegistry());
        Bson filter = operation.filter(query);
        if (logic != null) {
            Bson change = Updates.set(logic.getColumn(), logic.getLogicDeleteValue());
            return Mono.from(executeUpdate(filter, change, asUpdate(options), one))
                    .map(result -> result.wasAcknowledged() ? result.getModifiedCount() : 0L);
        }
        Publisher<DeleteResult> result;
        if (one) {
            result = session == null ? collection.deleteOne(filter, options)
                    : collection.deleteOne(session, filter, options);
        } else {
            result = session == null ? collection.deleteMany(filter, options)
                    : collection.deleteMany(session, filter, options);
        }
        return Mono.from(result).map(value -> value.wasAcknowledged() ? value.getDeletedCount() : 0L);
    }

    private static UpdateOptions asUpdate(DeleteOptions options) {
        UpdateOptions update = new UpdateOptions().collation(options.getCollation())
                .comment(options.getComment()).let(options.getLet());
        if (options.getHint() != null) {
            update.hint(options.getHint());
        }
        if (options.getHintString() != null) {
            update.hintString(options.getHintString());
        }
        return update;
    }

    ReactiveOperation operation() {
        return operation;
    }
}
