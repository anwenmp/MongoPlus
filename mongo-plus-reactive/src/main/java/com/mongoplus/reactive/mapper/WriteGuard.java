package com.mongoplus.reactive.mapper;

import com.mongodb.client.model.Collation;
import com.mongodb.client.model.DeleteOptions;
import com.mongodb.client.model.ReplaceOptions;
import com.mongodb.client.model.UpdateOptions;
import com.mongoplus.reactive.interceptor.ReactiveOperation;
import org.bson.BsonDocument;
import org.bson.BsonValue;
import org.bson.Document;
import org.bson.codecs.configuration.CodecRegistry;
import org.bson.conversions.Bson;

import java.lang.reflect.Method;
import java.util.Map;
import java.util.Objects;
import java.util.function.BiConsumer;

/** 写入前检查隔离字段。普通过滤条件不能阻止把已匹配的文档移动到另一个租户。 */
final class WriteGuard {

    // 覆盖集合可能设置的大小写不敏感排序规则，避免不同租户的字符串标识被判为相等。
    static final Collation SIMPLE = Collation.builder().locale("simple").build();
    private static final BiConsumer<UpdateOptions, UpdateOptions> UPDATE_EXTRAS = writeExtras(UpdateOptions.class);
    private static final BiConsumer<ReplaceOptions, ReplaceOptions> REPLACE_EXTRAS = writeExtras(ReplaceOptions.class);
    private static final BiConsumer<DeleteOptions, DeleteOptions> DELETE_EXTRAS = commonExtras(
            DeleteOptions.class, DeleteOptions.class);
    private static final BiConsumer<DeleteOptions, UpdateOptions> LOGICAL_DELETE_EXTRAS = commonExtras(
            DeleteOptions.class, UpdateOptions.class);

    private WriteGuard() {
    }

    private static void options(ReactiveOperation operation, boolean upsert, Collation collation) {
        if (operation.isRestricted() && (upsert || collation != null && !SIMPLE.equals(collation))) {
            throw new UnsupportedOperationException("受隔离约束的写入不支持 upsert 或自定义排序规则");
        }
    }

    // Driver 4.9.1 在编码写入 hint 时传入空 CodecRegistry。先用集合的注册表解析 Document 等实现。
    private static BsonDocument encodeHint(Bson hint, CodecRegistry registry) {
        return hint == null ? null : hint.toBsonDocument(Document.class, registry);
    }

    // Options 是调用方可重复使用的可变对象。添加隔离选项或编码 hint 时只修改副本。
    static UpdateOptions scoped(ReactiveOperation operation, UpdateOptions value, CodecRegistry registry) {
        options(operation, value.isUpsert(), value.getCollation());
        if (!operation.isRestricted() && value.getHint() == null) {
            return value;
        }
        UpdateOptions copy = new UpdateOptions().upsert(value.isUpsert()).arrayFilters(value.getArrayFilters())
                .collation(operation.isRestricted() ? SIMPLE : value.getCollation())
                .bypassDocumentValidation(value.getBypassDocumentValidation())
                .hint(encodeHint(value.getHint(), registry)).hintString(value.getHintString());
        UPDATE_EXTRAS.accept(value, copy);
        return copy;
    }

    static ReplaceOptions scoped(ReactiveOperation operation, ReplaceOptions value, CodecRegistry registry) {
        options(operation, value.isUpsert(), value.getCollation());
        if (!operation.isRestricted() && value.getHint() == null) {
            return value;
        }
        ReplaceOptions copy = new ReplaceOptions().upsert(value.isUpsert())
                .collation(operation.isRestricted() ? SIMPLE : value.getCollation())
                .bypassDocumentValidation(value.getBypassDocumentValidation())
                .hint(encodeHint(value.getHint(), registry)).hintString(value.getHintString());
        REPLACE_EXTRAS.accept(value, copy);
        return copy;
    }

    // 4.4.2 没有写入 comment/let，4.9.1 没有 sort。按方法独立检测，避免一个缺失影响其余选项。
    private static <O> BiConsumer<O, O> writeExtras(Class<O> type) {
        return commonExtras(type, type).andThen(option(type, type, "getSort", "sort", Bson.class));
    }

    private static <S, T> BiConsumer<S, T> commonExtras(Class<S> from, Class<T> to) {
        return option(from, to, "getComment", "comment", BsonValue.class)
                .andThen(option(from, to, "getLet", "let", Bson.class));
    }

    private static <S, T> BiConsumer<S, T> option(Class<S> from, Class<T> to, String read, String write, Class<?> arg) {
        try {
            Method getter = from.getMethod(read);
            Method setter = to.getMethod(write, arg);
            return (source, target) -> {
                try {
                    Object value = getter.invoke(source);
                    if (value != null) {
                        setter.invoke(target, value);
                    }
                } catch (ReflectiveOperationException e) {
                    throw new IllegalStateException("无法复制写入选项 " + write, e);
                }
            };
        } catch (NoSuchMethodException legacyDriver) {
            return (source, target) -> { };
        }
    }

    static DeleteOptions scoped(ReactiveOperation operation, DeleteOptions value, CodecRegistry registry) {
        options(operation, false, value.getCollation());
        if (!operation.isRestricted() && value.getHint() == null) {
            return value;
        }
        DeleteOptions copy = new DeleteOptions().collation(operation.isRestricted() ? SIMPLE : value.getCollation())
                .hint(encodeHint(value.getHint(), registry)).hintString(value.getHintString());
        DELETE_EXTRAS.accept(value, copy);
        return copy;
    }

    static UpdateOptions asUpdate(DeleteOptions options) {
        UpdateOptions update = new UpdateOptions().collation(options.getCollation())
                .hint(options.getHint()).hintString(options.getHintString());
        LOGICAL_DELETE_EXTRAS.accept(options, update);
        return update;
    }

    static void fill(Document document, ReactiveOperation operation) {
        operation.getRequiredFields().forEach((field, required) -> {
            checkValue(field, required, document.get(field));
            document.put(field, required);
        });
    }

    static void strip(Document document, ReactiveOperation operation) {
        operation.getRequiredFields().forEach((field, required) ->
                checkValue(field, required, document.remove(field)));
    }

    private static void checkValue(String field, Object required, Object value) {
        if (value != null && !Objects.equals(required, value)) {
            throw new IllegalArgumentException("写入的字段不满足隔离约束: " + field);
        }
    }

    static void update(BsonDocument changes, ReactiveOperation operation) {
        if (changes.isEmpty()) {
            throw new IllegalArgumentException("更新操作不能为空");
        }
        for (Map.Entry<String, BsonValue> entry : changes.entrySet()) {
            if (!entry.getKey().startsWith("$") || !entry.getValue().isDocument()) {
                throw new IllegalArgumentException("需要更新操作符和字段文档: " + entry.getKey());
            }
            BsonDocument parameters = entry.getValue().asDocument();
            parameters.keySet().forEach(key -> checkPath(operation, key));
            if ("$rename".equals(entry.getKey())) {
                for (BsonValue value : parameters.values()) {
                    if (!value.isString()) {
                        throw new IllegalArgumentException("$rename 目标必须是字段路径");
                    }
                    checkPath(operation, value.asString().getValue());
                }
            }
        }
    }

    private static void checkPath(ReactiveOperation operation, String name) {
        int dot = name.indexOf('.');
        String root = dot < 0 ? name : name.substring(0, dot);
        if ("_id".equals(root) || operation.getRequiredFields().containsKey(root)) {
            throw new IllegalArgumentException("禁止修改受保护字段: " + root);
        }
    }
}
