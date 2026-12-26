package com.mongoplus.reactive.mapper;

import com.mongoplus.reactive.ReactiveMongoPlus;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.reflect.Constructor;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.ParameterizedType;
import java.lang.reflect.Proxy;
import java.lang.reflect.Type;
import java.lang.reflect.TypeVariable;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/** 代理用户 Mapper 接口，保留接口默认方法中的 this，以便继续调用同一 Mapper。 */
public final class ReactiveMapperProxy implements InvocationHandler {

    private final ReactiveMongoMapper<?> target;
    private final Map<Method, MethodHandle> methods = new ConcurrentHashMap<>();

    private ReactiveMapperProxy(ReactiveMongoMapper<?> target) {
        this.target = target;
    }

    public static <M extends ReactiveMongoMapper<?>> M create(Class<M> type, ReactiveMongoPlus client) {
        if (!type.isInterface() || !ReactiveMongoMapper.class.isAssignableFrom(type)) {
            throw new IllegalArgumentException("需要继承 ReactiveMongoMapper 的接口: " + type.getName());
        }
        Class<?> entityClass = resolve(type, new HashMap<>());
        if (entityClass == null) {
            throw new IllegalArgumentException("无法解析 Mapper 的实体类型: " + type.getName());
        }
        ReactiveMapperProxy handler = new ReactiveMapperProxy(client.mapper(entityClass));
        return type.cast(Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[]{type}, handler));
    }

    private static Class<?> resolve(Class<?> type, Map<TypeVariable<?>, Type> bindings) {
        for (Type parent : type.getGenericInterfaces()) {
            Map<TypeVariable<?>, Type> resolved = new HashMap<>(bindings);
            Class<?> raw;
            if (parent instanceof ParameterizedType) {
                ParameterizedType parameterized = (ParameterizedType) parent;
                raw = (Class<?>) parameterized.getRawType();
                Type[] arguments = parameterized.getActualTypeArguments();
                TypeVariable<?>[] parameters = raw.getTypeParameters();
                for (int i = 0; i < arguments.length; i++) {
                    Type argument = arguments[i];
                    resolved.put(parameters[i], bindings.getOrDefault(argument, argument));
                }
            } else {
                raw = (Class<?>) parent;
            }
            if (raw == ReactiveMongoMapper.class) {
                Type value = resolved.get(raw.getTypeParameters()[0]);
                return value instanceof Class ? (Class<?>) value : null;
            }
            if (ReactiveMongoMapper.class.isAssignableFrom(raw)) {
                Class<?> found = resolve(raw, resolved);
                if (found != null) {
                    return found;
                }
            }
        }
        return null;
    }

    @Override
    public Object invoke(Object proxy, Method method, Object[] arguments) throws Throwable {
        if (method.getDeclaringClass() == Object.class) {
            switch (method.getName()) {
                case "equals":
                    return proxy == arguments[0];
                case "hashCode":
                    return System.identityHashCode(proxy);
                default:
                    return "ReactiveMongoMapper<" + target.getEntityClass().getName() + ">";
            }
        }
        if (method.isDefault()) {
            MethodHandle handle = methods.computeIfAbsent(method, ReactiveMapperProxy::defaultMethod);
            return handle.bindTo(proxy).invokeWithArguments(arguments == null ? new Object[0] : arguments);
        }
        if (method.getDeclaringClass() != ReactiveMongoMapper.class) {
            throw new UnsupportedOperationException("自定义 Mapper 方法必须提供 default 实现: " + method);
        }
        try {
            return method.invoke(target, arguments);
        } catch (InvocationTargetException ex) {
            throw ex.getCause();
        }
    }

    private static MethodHandle defaultMethod(Method method) {
        Class<?> owner = method.getDeclaringClass();
        try {
            MethodHandles.Lookup lookup;
            try {
                Method factory = MethodHandles.class.getMethod("privateLookupIn", Class.class, MethodHandles.Lookup.class);
                lookup = (MethodHandles.Lookup) factory.invoke(null, owner, MethodHandles.lookup());
            } catch (NoSuchMethodException java8) {
                Constructor<MethodHandles.Lookup> constructor =
                        MethodHandles.Lookup.class.getDeclaredConstructor(Class.class, int.class);
                constructor.setAccessible(true);
                int modes = MethodHandles.Lookup.PRIVATE | MethodHandles.Lookup.PROTECTED
                        | MethodHandles.Lookup.PACKAGE | MethodHandles.Lookup.PUBLIC;
                lookup = constructor.newInstance(owner, modes);
            }
            return lookup.unreflectSpecial(method, owner);
        } catch (ReflectiveOperationException ex) {
            throw new IllegalStateException("无法调用 Mapper 接口默认方法: " + method, ex);
        }
    }
}
