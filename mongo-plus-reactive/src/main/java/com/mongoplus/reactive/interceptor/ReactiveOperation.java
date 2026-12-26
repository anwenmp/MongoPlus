package com.mongoplus.reactive.interceptor;

import com.mongodb.client.model.Filters;
import org.bson.Document;
import org.bson.conversions.Bson;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * 当前订阅的操作描述。限制条件只允许追加，不能覆盖先前拦截器的约束。
 * 字段名均为实际 BSON 字段名。实例只在拦截器调用期间可用。
 */
public final class ReactiveOperation {

    public enum Kind {
        FIND, COUNT, DISTINCT, AGGREGATE, INSERT, UPDATE, REPLACE, DELETE
    }

    private final Kind kind;
    private final Class<?> entityType;
    private final String dataSource;
    private final String database;
    private final String collection;
    private final List<Bson> conditions = new ArrayList<>();
    private final Map<String, Object> requiredFields = new LinkedHashMap<>();

    public ReactiveOperation(Kind kind, Class<?> entityType, String dataSource, String database, String collection) {
        this.kind = kind;
        this.entityType = entityType;
        this.dataSource = dataSource;
        this.database = database;
        this.collection = collection;
    }

    public Kind getKind() {
        return kind;
    }

    public Class<?> getEntityType() {
        return entityType;
    }

    public String getDataSource() {
        return dataSource;
    }

    public String getDatabase() {
        return database;
    }

    public String getCollection() {
        return collection;
    }

    /** 对读取、更新和删除追加过滤条件，插入请使用 requireField。 */
    public void and(Bson filter) {
        if (kind == Kind.INSERT) {
            throw new IllegalStateException("插入不能使用查询过滤条件，请使用 requireField");
        }
        conditions.add(Objects.requireNonNull(filter, "filter"));
    }

    /**
     * 限制当前操作的顶层字段。读写按该值过滤，插入和替换时补全，禁止通过更新运算符修改。
     */
    public void requireField(String field, Object value) {
        if (field == null || field.trim().isEmpty() || field.startsWith("$")
                || field.contains(".") || "_id".equals(field)) {
            throw new IllegalArgumentException("需要有效的顶层字段名");
        }
        Objects.requireNonNull(value, "value");
        Object existing = requiredFields.putIfAbsent(field, value);
        if (existing != null && !existing.equals(value)) {
            throw new IllegalArgumentException("字段约束冲突: " + field);
        }
        if (existing == null && kind != Kind.INSERT) {
            // 仅使用等值表达式也会匹配包含该值的数组，不能让一个文档同时归属多个租户。
            and(new Document(field, new Document("$eq", value)
                    .append("$not", new Document("$type", "array"))));
        }
    }

    public Map<String, Object> getRequiredFields() {
        return Collections.unmodifiableMap(requiredFields);
    }

    public boolean isRestricted() {
        return !conditions.isEmpty();
    }

    /** 将多个条件用 $and 组合，保留调用方的同名字段限制。 */
    public Bson filter(Bson original) {
        if (conditions.isEmpty()) {
            return original;
        }
        List<Bson> filters = new ArrayList<>(conditions);
        if (original != null) {
            filters.add(original);
        }
        return filters.size() == 1 ? filters.get(0) : Filters.and(filters);
    }
}
