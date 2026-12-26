package com.mongoplus.reactive.mapper;

import com.mongodb.client.model.Collation;
import com.mongoplus.reactive.interceptor.ReactiveOperation;
import org.bson.Document;

import java.util.Map;
import java.util.Objects;

/** 写入前检查隔离字段。普通过滤条件不能阻止把已匹配的文档移动到另一个租户。 */
final class WriteGuard {

    private WriteGuard() {
    }

    static void options(ReactiveOperation operation, boolean upsert, Collation collation) {
        if (operation.isRestricted() && (upsert || collation != null)) {
            throw new UnsupportedOperationException("受隔离约束的写入不支持 upsert 或自定义排序规则");
        }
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

    static void update(Document changes, ReactiveOperation operation) {
        if (changes.isEmpty()) {
            throw new IllegalArgumentException("更新操作不能为空");
        }
        for (Map.Entry<String, Object> entry : changes.entrySet()) {
            if (!entry.getKey().startsWith("$") || !(entry.getValue() instanceof Map)) {
                throw new IllegalArgumentException("需要更新操作符和字段文档: " + entry.getKey());
            }
            Map<?, ?> parameters = (Map<?, ?>) entry.getValue();
            parameters.keySet().forEach(key -> checkPath(operation, key));
            if ("$rename".equals(entry.getKey())) {
                parameters.values().forEach(value -> checkPath(operation, value));
            }
        }
    }

    private static void checkPath(ReactiveOperation operation, Object path) {
        String name = path.toString();
        int dot = name.indexOf('.');
        String root = dot < 0 ? name : name.substring(0, dot);
        if ("_id".equals(root) || operation.getRequiredFields().containsKey(root)) {
            throw new IllegalArgumentException("禁止修改受保护字段: " + root);
        }
    }
}
