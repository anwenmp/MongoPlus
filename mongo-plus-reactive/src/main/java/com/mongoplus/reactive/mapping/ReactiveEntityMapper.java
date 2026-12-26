package com.mongoplus.reactive.mapping;

import com.mongoplus.annotation.collection.CollectionField;
import com.mongoplus.annotation.collection.CollectionName;
import com.mongoplus.annotation.datasource.MongoDs;
import com.mongoplus.cache.global.PropertyCache;
import com.mongoplus.enums.IdTypeEnum;
import com.mongoplus.handlers.TypeHandler;
import com.mongoplus.handlers.collection.AnnotationOperate;
import com.mongoplus.incrementer.IdentifierGenerator;
import com.mongoplus.incrementer.id.IdWorker;
import com.mongoplus.incrementer.id.ULID;
import com.mongoplus.mapping.FieldInformation;
import com.mongoplus.toolkit.ObjectIdUtil;
import com.mongoplus.toolkit.StringUtils;
import org.bson.Document;
import org.bson.types.ObjectId;

import java.lang.reflect.Array;
import java.lang.reflect.Constructor;
import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ThreadLocalRandom;

/**
 * 在当前订阅中完成实体和文档之间的内存转换。复用 core 字段元数据和类型策略，
 * 不执行同步框架的读写处理器、数据库自增或 DBRef 查询。
 * 自定义映射、字段 TypeHandler 和 ID 生成器都必须是非阻塞的。
 */
public class ReactiveEntityMapper {

    private final IdentifierGenerator generator;
    private final ReactiveValues values = new ReactiveValues(this);

    /** 使用本地 ObjectId、UUID 和 ULID 生成规则。 */
    public ReactiveEntityMapper() {
        this(null);
    }

    /** 为 ASSIGN_ID 指定非阻塞生成器，避免默认雪花算法的网络探测和时钟等待。 */
    public ReactiveEntityMapper(IdentifierGenerator generator) {
        this.generator = generator;
    }

    /** 获取实体的静态集合名，未指定时沿用 core 的集合命名规则。 */
    public String collectionName(Class<?> type) {
        ReactiveEntityFields.forType(type);
        CollectionName annotation = type.getAnnotation(CollectionName.class);
        if (annotation != null && StringUtils.isNotBlank(annotation.value())) {
            return staticName(annotation.value());
        }
        return AnnotationOperate.getCollectionName(type);
    }

    /** 获取实体指定的数据库，未指定时由连接决定。 */
    public String databaseName(Class<?> type) {
        CollectionName annotation = type.getAnnotation(CollectionName.class);
        return annotation == null ? null : staticName(annotation.database());
    }

    /** 仅读取静态数据源标识，未指定时返回 null。 */
    public String dataSourceName(Class<?> type) {
        MongoDs annotation = type.getAnnotation(MongoDs.class);
        if (annotation == null) {
            return null;
        }
        if (annotation.dsHandler() != Void.class) {
            throw new UnsupportedOperationException("Reactive mapping does not support @MongoDs.dsHandler");
        }
        return staticName(annotation.value());
    }

    private static String staticName(String name) {
        if (name.contains("#{") || name.contains("${")) {
            throw new UnsupportedOperationException("Reactive mapping requires a static namespace");
        }
        return StringUtils.isBlank(name) ? null : name;
    }

    /** 将 Java 属性名转换为物理字段名。未声明的属性视为物理字段名。 */
    public String fieldName(Class<?> type, String property) {
        for (FieldInformation field : ReactiveEntityFields.forType(type).properties) {
            if (field.getField().getName().equals(property)) {
                return field.isId() ? "_id" : ReactiveEntityFields.name(field);
            }
        }
        return property;
    }

    /** 读取实体中的原始主键值，不生成主键。 */
    public Object getId(Object entity) {
        if (entity instanceof Map) {
            return ((Map<?, ?>) entity).get("_id");
        }
        FieldInformation id = ReactiveEntityFields.forType(entity.getClass()).id;
        return id == null ? null : id.getValue(entity);
    }

    /** 与实体写入统一主键类型。原生文档保留调用方指定的 BSON 类型。 */
    public Object idValue(Class<?> type, Object id) {
        if (id instanceof String && ReactiveEntityFields.forType(type).id != null) {
            return ObjectIdUtil.convertObjectId(id);
        }
        return id;
    }

    /** 映射普通写入，保留已有主键，不分配新主键。 */
    public Document write(Object entity) {
        Objects.requireNonNull(entity, "entity");
        if (entity instanceof Iterable || entity.getClass().isArray() || values.isSimple(entity)) {
            throw new IllegalArgumentException("Expected an entity or map, got " + entity.getClass().getName());
        }
        Set<Object> path = Collections.newSetFromMap(new IdentityHashMap<>());
        return (Document) writeValue(entity, true, path);
    }

    /** 插入前完成映射和主键回填。该方法应在订阅时调用，早于驱动发送命令。 */
    @SuppressWarnings("unchecked")
    public Document writeForInsert(Object entity) {
        Document document = write(entity);
        if (document.get("_id") != null) {
            return document;
        }
        if (entity instanceof Map) {
            ObjectId id = new ObjectId();
            ((Map<String, Object>) entity).put("_id", id);
            return document.append("_id", id);
        }
        FieldInformation field = ReactiveEntityFields.forType(entity.getClass()).id;
        if (field != null) {
            Object generated = Objects.requireNonNull(generateId(field.getId().type(), entity), "Missing generated ID");
            Object id = values.read(generated, field.getTypeClass());
            field.setValue(entity, id);
            putId(document, field, idValue(entity.getClass(), id));
        }
        return document;
    }

    /** 允许子类实现自己的本地主键生成规则。 */
    protected Object generateId(IdTypeEnum type, Object entity) {
        switch (type) {
            case OBJECT_ID:
                return new ObjectId();
            case ASSIGN_UUID:
                return IdWorker.get32UUID();
            case ASSIGN_ULID:
                // 避免在每次订阅中初始化 SecureRandom 并读取系统熵源。
                return new ULID(ThreadLocalRandom.current()).nextULID();
            case ASSIGN_ID:
                if (generator != null) {
                    return generator.nextId(entity);
                }
                throw new UnsupportedOperationException("ASSIGN_ID requires a non-blocking IdentifierGenerator");
            default:
                throw new UnsupportedOperationException("Reactive mapping cannot generate " + type + " IDs");
        }
    }

    private static void putId(Document document, FieldInformation field, Object id) {
        document.put("_id", id);
        if (field.getId().saveField()) {
            document.put(ReactiveEntityFields.name(field), id);
        }
    }

    private Object writeValue(Object value, boolean root, Set<Object> path) {
        if (value == null || values.isSimple(value)) {
            return values.write(value);
        }
        if (!path.add(value)) {
            throw new IllegalArgumentException("Cyclic reference while mapping " + value.getClass().getName());
        }
        try {
            if (value instanceof Map) {
                Document document = new Document();
                ((Map<?, ?>) value).forEach((key, item) ->
                        document.put(Objects.requireNonNull(key).toString(), writeValue(item, false, path)));
                return document;
            }
            if (value instanceof Iterable || value.getClass().isArray()) {
                List<Object> result = new ArrayList<>();
                if (value instanceof Iterable) {
                    ((Iterable<?>) value).forEach(item -> result.add(writeValue(item, false, path)));
                } else {
                    for (int i = 0; i < Array.getLength(value); i++) {
                        result.add(writeValue(Array.get(value, i), false, path));
                    }
                }
                return result;
            }
            return writeFields(value, root, path);
        } finally {
            path.remove(value);
        }
    }

    private Document writeFields(Object entity, boolean root, Set<Object> path) {
        Document document = new Document();
        for (FieldInformation field : ReactiveEntityFields.forType(entity.getClass()).properties) {
            Object value = field.getValue(entity);
            if (root && field.isId()) {
                if (value != null) {
                    putId(document, field, idValue(entity.getClass(), value));
                }
                continue;
            }
            String name = ReactiveEntityFields.name(field);
            CollectionField mapping = field.getAnnotation(CollectionField.class);
            if (mapping != null && mapping.isObjectId()) {
                value = ObjectIdUtil.getObjectIdValue(value);
            }
            TypeHandler<Object> handler = handler(mapping);
            Object converted = handler == null ? null : handler.setParameter(name, value);
            if (converted != null) {
                document.put(name, converted);
            } else if (value != null || !PropertyCache.ignoringNull || mapping != null && !mapping.ignoreNull()) {
                document.put(name, writeValue(value, false, path));
            }
        }
        return document;
    }

    /** 映射查询结果或投影。投影中缺失的字段保留目标类型的初始值。 */
    public <T> T read(Document document, Class<T> type) {
        return document == null ? null : readFields(document, type, true);
    }

    <T> T readFields(Document document, Class<T> type, boolean root) {
        if (type.isInstance(document)) {
            return type.cast(document);
        }
        if (Map.class.isAssignableFrom(type)) {
            return type.cast(values.read(document, type));
        }
        ReactiveEntityFields fields = ReactiveEntityFields.forType(type);
        T target = instantiate(type);
        for (FieldInformation field : fields.properties) {
            String name = root && field.isId() ? "_id" : ReactiveEntityFields.name(field);
            Object value = document.get(name);
            if (value == null) {
                // 投影省略字段时保留构造器默认值，显式 BSON null 需要覆盖引用类型的默认值。
                if (document.containsKey(name) && !field.getTypeClass().isPrimitive()) {
                    field.setValue(target, null);
                }
                continue;
            }
            TypeHandler<Object> handler = handler(field.getAnnotation(CollectionField.class));
            Object converted = handler == null ? null : handler.getResult(value);
            field.setValue(target, converted != null ? converted : values.read(value, field.getField().getGenericType()));
        }
        return target;
    }

    @SuppressWarnings("unchecked")
    private static TypeHandler<Object> handler(CollectionField mapping) {
        return mapping == null || mapping.typeHandler() == Void.class ? null
                : (TypeHandler<Object>) instantiate(mapping.typeHandler());
    }

    static <T> T instantiate(Class<T> type) {
        try {
            Constructor<T> constructor = type.getDeclaredConstructor();
            constructor.setAccessible(true);
            return constructor.newInstance();
        } catch (ReflectiveOperationException e) {
            throw new IllegalArgumentException("Cannot instantiate " + type.getName() + " using a no-arg constructor", e);
        }
    }
}
