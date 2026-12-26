package com.mongoplus.reactive.mapper;

import com.mongodb.BasicDBObject;
import com.mongodb.client.model.Aggregates;
import com.mongodb.client.model.Collation;
import com.mongodb.reactivestreams.client.AggregatePublisher;
import com.mongoplus.aggregate.Aggregate;
import com.mongoplus.enums.AggregateOptionsEnum;
import com.mongoplus.reactive.interceptor.ReactiveOperation;
import org.bson.BsonDocument;
import org.bson.BsonValue;
import org.bson.Document;
import org.bson.codecs.configuration.CodecRegistry;
import org.bson.conversions.Bson;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.TimeUnit;

/** 已绑定隔离条件的管道只允许处理当前输入，避免从其他集合或独立数据源重新读入文档。 */
final class ReactiveAggregate {

    private static final Set<String> LOCAL_STAGES = new HashSet<>(Arrays.asList(
            "$match", "$sort", "$skip", "$limit", "$project", "$unset", "$set", "$addFields",
            "$replaceRoot", "$replaceWith", "$count", "$group", "$sortByCount", "$unwind", "$bucket",
            "$bucketAuto", "$sample", "$redact", "$setWindowFields", "$densify", "$fill", "$facet"));

    private ReactiveAggregate() {
    }

    private static void comment(AggregatePublisher<Document> target, BsonValue value) {
        if (value.isString()) {
            target.comment(value.asString().getValue());
            return;
        }
        // 4.4.2 只有字符串重载，不能把结构化 BSON 悄悄转成文本。
        try {
            AggregatePublisher.class.getMethod("comment", BsonValue.class).invoke(target, value);
        } catch (NoSuchMethodException e) {
            throw new UnsupportedOperationException("当前驱动的聚合 comment 只支持字符串", e);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException("无法设置聚合 comment", e);
        }
    }

    static List<Bson> pipeline(Aggregate<?> aggregate, ReactiveOperation operation, CodecRegistry registry) {
        if (aggregate.isSkip()) {
            throw new UnsupportedOperationException("响应式查询不支持写入型聚合");
        }
        List<Bson> result = new ArrayList<>();
        if (operation.isRestricted()) {
            result.add(Aggregates.match(operation.filter(null)));
        }
        for (Bson stage : aggregate.getAggregateConditionList()) {
            BsonDocument bson = stage.toBsonDocument(Document.class, registry);
            validate(bson, operation.isRestricted());
            result.add(bson);
        }
        return result;
    }

    private static void validate(BsonDocument stage, boolean restricted) {
        if (stage.size() != 1) {
            throw new IllegalArgumentException("聚合阶段必须包含一个操作符");
        }
        String name = stage.getFirstKey();
        if ("$merge".equals(name) || "$out".equals(name)) {
            throw new UnsupportedOperationException("响应式查询不支持写入型聚合: " + name);
        }
        if (restricted && !LOCAL_STAGES.contains(name)) {
            throw new UnsupportedOperationException("无法保证该聚合阶段遵循隔离条件: " + name);
        }
        if (restricted && "$facet".equals(name)) {
            for (BsonValue pipeline : stage.getDocument(name).values()) {
                for (BsonValue child : pipeline.asArray()) {
                    validate(child.asDocument(), true);
                }
            }
        }
    }

    static void options(AggregatePublisher<Document> target, BasicDBObject options, boolean restricted) {
        for (String key : options.keySet()) {
            AggregateOptionsEnum option = Objects.requireNonNull(AggregateOptionsEnum.getByOptions(key), key);
            switch (option) {
                case ALLOW_DISK_USE:
                    target.allowDiskUse(options.getBoolean(key));
                    break;
                case BATCH_SIZE:
                    target.batchSize(options.getInt(key));
                    break;
                case COLLATION:
                    if (restricted && !WriteGuard.SIMPLE.equals(options.get(key))) {
                        throw new UnsupportedOperationException("隔离聚合不允许更改排序规则");
                    }
                    target.collation((Collation) options.get(key));
                    break;
                case MAX_TIME_MS:
                    target.maxTime(options.getLong(key), TimeUnit.MILLISECONDS);
                    break;
                case MAX_AWAIT_TIME_MS:
                    target.maxAwaitTime(options.getLong(key), TimeUnit.MILLISECONDS);
                    break;
                case BYPASS_DOCUMENT_VALIDATION:
                    target.bypassDocumentValidation(options.getBoolean(key));
                    break;
                case COMMENT:
                    comment(target, (BsonValue) options.get(key));
                    break;
                case COMMENT_STR:
                    target.comment(options.getString(key));
                    break;
                case HINT:
                case HINT_STR:
                    // 两个重载使用相同的 "hint" 键，以实际参数类型选择驱动方法。
                    Object hint = options.get(key);
                    if (hint instanceof String) {
                        target.hintString((String) hint);
                    } else {
                        target.hint((Bson) hint);
                    }
                    break;
                case LET:
                    target.let((Bson) options.get(key));
                    break;
                default:
                    throw new UnsupportedOperationException("无法处理聚合选项: " + key);
            }
        }
    }
}
