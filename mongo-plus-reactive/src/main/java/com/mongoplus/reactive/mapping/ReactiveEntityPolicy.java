package com.mongoplus.reactive.mapping;

import com.mongoplus.annotation.collection.CollectionField;
import com.mongoplus.annotation.collection.CollectionLogic;
import com.mongoplus.annotation.collection.Version;
import com.mongoplus.annotation.logice.IgnoreLogic;
import com.mongoplus.enums.LogicDataType;
import com.mongoplus.mapping.FieldInformation;
import com.mongoplus.model.LogicDeleteResult;
import com.mongoplus.toolkit.StringUtils;
import org.bson.Document;

import java.util.Objects;

/**
 * 单个实体的逻辑删除和乐观锁规则。只解析注解并维护实体值，过滤条件和写操作交由响应式 Mapper 构造。
 */
public final class ReactiveEntityPolicy {
    private final FieldInformation logicField;
    private final LogicDeleteResult logic;
    private final FieldInformation version;
    private final String versionField;

    /** 按实体字段类型解析规则，冲突的字段或类型在首次使用前即报错。 */
    public ReactiveEntityPolicy(Class<?> type, ReactiveEntityMapper mapper) {
        ReactiveEntityFields fields = ReactiveEntityFields.forType(type);
        version = fields.single(Version.class);
        if (version != null) {
            Class<?> valueType = version.getTypeClass();
            if (valueType != Integer.class && valueType != int.class && valueType != Long.class && valueType != long.class) {
                throw new IllegalArgumentException("@Version requires int or long on " + version.getField());
            }
        }
        versionField = version == null ? null : column(type, mapper, version);
        logicField = type.isAnnotationPresent(IgnoreLogic.class) ? null : fields.single(CollectionLogic.class);
        logic = logicField == null ? null : logicRule(logicField, column(type, mapper, logicField));
        if (logic != null && logic.getColumn().equals(versionField)) {
            throw new IllegalArgumentException("@CollectionLogic and @Version must use different fields");
        }
    }

    private static String column(Class<?> type, ReactiveEntityMapper mapper, FieldInformation field) {
        String name = mapper.fieldName(type, field.getField().getName());
        CollectionField mapping = field.getAnnotation(CollectionField.class);
        if (field.isId() || "_id".equals(name) || StringUtils.isBlank(name)
                || mapping != null && (!mapping.exist() || mapping.isObjectId() || mapping.typeHandler() != Void.class)) {
            throw new IllegalArgumentException("Conflicting mapping on " + field.getField());
        }
        return name;
    }

    private static LogicDeleteResult logicRule(FieldInformation field, String name) {
        CollectionLogic annotation = field.getAnnotation(CollectionLogic.class);
        LogicDataType type = logicType(field.getTypeClass());
        if (annotation.delType() != LogicDataType.DEFAULT && annotation.delType() != type) {
            throw new IllegalArgumentException("@CollectionLogic.delType conflicts with " + field.getField());
        }
        LogicDeleteResult result = new LogicDeleteResult();
        result.setColumn(name);
        result.setLogicDataType(type);
        if (StringUtils.isNotBlank(annotation.value())) {
            result.setLogicNotDeleteValue(annotation.value());
        }
        if (StringUtils.isNotBlank(annotation.delval())) {
            result.setLogicDeleteValue(annotation.delval());
        }
        Object active = result.getLogicNotDeleteValue();
        Object deleted = result.getLogicDeleteValue();
        if (active == null || deleted == null || active.equals(deleted)) {
            throw new IllegalArgumentException("Invalid @CollectionLogic values on " + field.getField());
        }
        return result;
    }

    private static LogicDataType logicType(Class<?> type) {
        if (type == Integer.class || type == int.class) return LogicDataType.INTEGER;
        if (type == Long.class || type == long.class) return LogicDataType.LONG;
        if (type == Boolean.class || type == boolean.class) return LogicDataType.BOOLEAN;
        if (type == String.class) return LogicDataType.STRING;
        throw new IllegalArgumentException("Unsupported @CollectionLogic field type " + type.getName());
    }

    /** 未启用逻辑删除时返回 null。 */
    public LogicDeleteResult getLogic() {
        return logic;
    }

    /** 返回版本字段的物理名称，无版本时返回 null。 */
    public String getVersionField() {
        return versionField;
    }

    /** 为缺失的版本或逻辑删除标记写入默认值，并同步回实体。 */
    public void prepareInsert(Object entity, Document document) {
        if (logic != null && document.get(logic.getColumn()) == null) {
            Object active = logic.getLogicNotDeleteValue();
            logicField.setValue(entity, active);
            document.put(logic.getColumn(), active);
        }
        if (version != null && document.get(versionField) == null) {
            Number initial = (Number) version.getValue(entity);
            if (initial == null) {
                initial = versionNumber(0);
                version.setValue(entity, initial);
            }
            document.put(versionField, initial);
        }
    }

    /** 仅计算下一版本。待数据库确认更新成功后，再通过 setVersion 回写。 */
    public Number nextVersion(Object entity) {
        if (version == null) {
            return null;
        }
        Number current = (Number) version.getValue(entity);
        if (current == null) {
            throw new IllegalArgumentException("Missing @Version value for " + versionField);
        }
        return versionNumber(Math.addExact(current.longValue(), 1L));
    }

    /** 用实体声明的整数类型回写更新后的版本，拒绝截断和溢出。 */
    public void setVersion(Object entity, Number next) {
        if (version != null) {
            Objects.requireNonNull(next, "next");
            if (!(next instanceof Integer || next instanceof Long)) {
                throw new IllegalArgumentException("Expected an int or long version");
            }
            version.setValue(entity, versionNumber(next.longValue()));
        }
    }

    private Number versionNumber(long value) {
        if (version.getTypeClass() == Integer.class || version.getTypeClass() == int.class) {
            return Math.toIntExact(value);
        }
        return value;
    }
}
