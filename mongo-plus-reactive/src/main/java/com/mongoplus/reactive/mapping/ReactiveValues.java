package com.mongoplus.reactive.mapping;

import com.mongodb.client.model.geojson.Geometry;
import com.mongoplus.strategy.conversion.impl.EnumConversionStrategy;
import com.mongoplus.strategy.mapping.impl.EnumMappingStrategy;
import com.mongoplus.toolkit.ClassTypeUtil;
import org.bson.BsonValue;
import org.bson.Document;
import org.bson.types.Binary;
import org.bson.types.ObjectId;

import java.lang.reflect.Array;
import java.lang.reflect.ParameterizedType;
import java.lang.reflect.Type;
import java.lang.reflect.WildcardType;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZoneOffset;
import java.time.temporal.Temporal;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;

/** 处理 BSON 标量和泛型容器，不进入同步转换器的全局处理链。 */
final class ReactiveValues {
    private final ReactiveEntityMapper mapper;
    private final EnumMappingStrategy enumWriter = new EnumMappingStrategy();
    private final EnumConversionStrategy<?> enumReader = new EnumConversionStrategy<>();

    ReactiveValues(ReactiveEntityMapper mapper) {
        this.mapper = mapper;
    }

    boolean isSimple(Object value) {
        return value instanceof String || value instanceof Number || value instanceof Boolean
                || value instanceof Character || value instanceof Enum || value instanceof byte[]
                || value instanceof Date || value instanceof Temporal || value instanceof UUID
                || value instanceof Geometry || value instanceof Pattern
                || value instanceof BsonValue || value.getClass().getName().startsWith("org.bson.types.");
    }

    Object write(Object value) {
        if (value instanceof Enum) {
            try {
                return enumWriter.mapping((Enum<?>) value);
            } catch (IllegalAccessException e) {
                throw new IllegalArgumentException("Cannot map enum " + value.getClass().getName(), e);
            }
        }
        if (value instanceof BigInteger) {
            return ((BigInteger) value).longValueExact();
        }
        return value instanceof Character ? value.toString() : value;
    }

    Object read(Object value, Type type) {
        if (value == null) {
            return null;
        }
        if (type instanceof WildcardType) {
            return read(value, ((WildcardType) type).getUpperBounds()[0]);
        }
        Class<?> target = ClassTypeUtil.getClassFromType(type);
        if (target == Object.class || type instanceof Class && target.isInstance(value)) {
            return value;
        }
        if (value instanceof Collection) {
            return readCollection((Collection<?>) value, type, target);
        }
        if (value instanceof Document) {
            if (Map.class.isAssignableFrom(target)) {
                return readMap((Document) value, type, target);
            }
            return mapper.readFields((Document) value, target, false);
        }
        if (target.isEnum()) {
            try {
                return enumReader.convertValue(value, target, null);
            } catch (IllegalAccessException e) {
                throw new IllegalArgumentException("Cannot map enum " + target.getName(), e);
            }
        }
        if (target == String.class) {
            return value.toString();
        }
        if (target == ObjectId.class && value instanceof String) {
            return new ObjectId((String) value);
        }
        if (target == byte[].class && value instanceof Binary) {
            return ((Binary) value).getData();
        }
        if (value instanceof Date) {
            // 与 Driver 的 JSR-310 Codec 一致，BSON DateTime 以 UTC 解释。
            Instant instant = ((Date) value).toInstant();
            if (target == Instant.class) return instant;
            LocalDateTime dateTime = LocalDateTime.ofInstant(instant, ZoneOffset.UTC);
            if (target == LocalDateTime.class) return dateTime;
            if (target == LocalDate.class) return dateTime.toLocalDate();
            if (target == LocalTime.class) return dateTime.toLocalTime();
        }
        if (value instanceof Number) {
            Number number = (Number) value;
            if (target == double.class || target == Double.class) return number.doubleValue();
            if (target == float.class || target == Float.class) return number.floatValue();
            BigDecimal decimal = new BigDecimal(number.toString());
            if (target == long.class || target == Long.class) return decimal.longValueExact();
            if (target == int.class || target == Integer.class) return decimal.intValueExact();
            if (target == short.class || target == Short.class) return decimal.shortValueExact();
            if (target == byte.class || target == Byte.class) return decimal.byteValueExact();
            if (target == BigInteger.class) return decimal.toBigIntegerExact();
            if (target == BigDecimal.class) return decimal;
        }
        if (target == char.class || target == Character.class) {
            if (value instanceof String && ((String) value).length() == 1) {
                return ((String) value).charAt(0);
            }
        }
        return value;
    }

    @SuppressWarnings("unchecked")
    private Object readCollection(Collection<?> source, Type type, Class<?> target) {
        if (target.isArray()) {
            Object array = Array.newInstance(target.getComponentType(), source.size());
            int i = 0;
            for (Object item : source) {
                Array.set(array, i++, read(item, target.getComponentType()));
            }
            return array;
        }
        Collection<Object> result;
        if (target.isInterface()) {
            result = Set.class.isAssignableFrom(target) ? new LinkedHashSet<>() : new ArrayList<>();
        } else {
            result = (Collection<Object>) ReactiveEntityMapper.instantiate(target);
        }
        Type element = argument(type, 0);
        source.forEach(item -> result.add(read(item, element)));
        return result;
    }

    @SuppressWarnings("unchecked")
    private Object readMap(Document source, Type type, Class<?> target) {
        Map<String, Object> result = target.isInterface() ? new LinkedHashMap<>()
                : (Map<String, Object>) ReactiveEntityMapper.instantiate(target);
        Type element = argument(type, 1);
        source.forEach((key, item) -> result.put(key, read(item, element)));
        return result;
    }

    private static Type argument(Type type, int index) {
        return type instanceof ParameterizedType
                ? ((ParameterizedType) type).getActualTypeArguments()[index] : Object.class;
    }
}
