package com.mongoplus.reactive.mapping;

import com.mongoplus.annotation.collection.CollectionField;
import com.mongoplus.annotation.collection.DBRef;
import com.mongoplus.annotation.collection.ExtraFields;
import com.mongoplus.annotation.collection.FieldBind;
import com.mongoplus.annotation.comm.Desensitization;
import com.mongoplus.annotation.comm.FieldEncrypt;
import com.mongoplus.cache.global.PropertyCache;
import com.mongoplus.enums.FieldFill;
import com.mongoplus.handlers.TypeHandler;
import com.mongoplus.mapping.FieldInformation;
import com.mongoplus.mapping.SimpleTypeInformation;
import com.mongoplus.toolkit.StringUtils;

import java.lang.annotation.Annotation;
import java.lang.reflect.Type;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** 只缓存字段元数据。读写时显式传入实例，避免不同订阅共享实体。 */
@SuppressWarnings("unchecked") // core 的 TypeInformation.getInstance() 使用方法级泛型，此处不读取实例。
final class ReactiveEntityFields extends SimpleTypeInformation<Class<?>> {

    private static final ClassValue<ReactiveEntityFields> CACHE = new ClassValue<ReactiveEntityFields>() {
        @Override
        protected ReactiveEntityFields computeValue(Class<?> type) {
            return new ReactiveEntityFields(type);
        }
    };

    static ReactiveEntityFields forType(Class<?> type) {
        return CACHE.get(type);
    }

    final List<FieldInformation> properties = new ArrayList<>();
    final FieldInformation id;

    private ReactiveEntityFields(Class<?> type) {
        // 使用 core 的父类扫描、可访问性及静态/合成字段过滤规则，不为查询元数据构造实体。
        super(type, new Type[0]);
        FieldInformation primaryKey = null;
        if (!Map.class.isAssignableFrom(type)) {
            Set<String> columns = new HashSet<>();
            for (FieldInformation field : getFields()) {
                CollectionField mapping = field.getAnnotation(CollectionField.class);
                if (mapping != null && !mapping.exist()) {
                    continue;
                }
                checkSupported(field, mapping);
                if (field.isId()) {
                    // SFunction 优先选择显式别名；未存储的别名会让按 getter 查询永远无法命中。
                    if (!field.getId().saveField() && mapping != null && StringUtils.isNotBlank(mapping.value())
                            && !"_id".equals(mapping.value())) {
                        throw new IllegalArgumentException("@ID 指定独立别名需要 saveField=true: " + field.getField());
                    }
                    register(columns, "_id", field);
                    primaryKey = field;
                    if (field.getId().saveField() && !"_id".equals(name(field))) {
                        register(columns, name(field), field);
                    }
                } else {
                    register(columns, name(field), field);
                }
                properties.add(field);
            }
        }
        id = primaryKey;
    }

    private static void register(Set<String> columns, String name, FieldInformation field) {
        if (!columns.add(name)) {
            throw new IllegalArgumentException("Duplicate mapped name '" + name + "' on " + field.getField());
        }
    }

    FieldInformation single(Class<? extends Annotation> annotation) {
        if (Map.class.isAssignableFrom(getClazz())) {
            return null;
        }
        List<FieldInformation> fields = getAnnotationFields(annotation);
        if (fields.size() > 1) {
            throw new IllegalArgumentException("Multiple @" + annotation.getSimpleName() + " fields on " + getClazz());
        }
        return fields.isEmpty() ? null : fields.get(0);
    }

    static String name(FieldInformation field) {
        CollectionField mapping = field.getAnnotation(CollectionField.class);
        if (mapping != null && StringUtils.isNotBlank(mapping.value())) {
            return mapping.value();
        }
        String property = field.getField().getName();
        return PropertyCache.camelToUnderline ? StringUtils.camelToUnderline(property) : property;
    }

    private static void checkSupported(FieldInformation field, CollectionField mapping) {
        for (Annotation annotation : field.getField().getDeclaredAnnotations()) {
            Class<?> type = annotation.annotationType();
            if (type == DBRef.class || type == FieldEncrypt.class || type == Desensitization.class
                    || type == ExtraFields.class || type == FieldBind.class
                    || type.getName().equals("com.mongoplus.annotation.SensitiveWord")) {
                throw unsupported(field, "@" + type.getSimpleName());
            }
        }
        if (mapping != null) {
            if (mapping.fill() != FieldFill.DEFAULT) {
                throw unsupported(field, "@CollectionField.fill");
            }
            if (mapping.typeHandler() != Void.class
                    && (field.isId() || !TypeHandler.class.isAssignableFrom(mapping.typeHandler()))) {
                throw unsupported(field, "@CollectionField.typeHandler");
            }
        }
    }

    private static UnsupportedOperationException unsupported(FieldInformation field, String feature) {
        return new UnsupportedOperationException("Reactive mapping does not support " + feature
                + " on " + field.getField());
    }
}
