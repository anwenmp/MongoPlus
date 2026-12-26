package com.mongoplus.reactive.interceptor;

import org.bson.types.ObjectId;
import reactor.util.context.Context;
import reactor.util.context.ContextView;

import java.util.Objects;
import java.util.function.Function;

/**
 * 以 Reactor Context 中的租户值限制 Mapper 访问。缺少租户时拒绝执行。
 * 在返回的 Mono 或 Flux 上调用 contextWrite(ReactiveTenantInterceptor.tenant(id))。
 */
public final class ReactiveTenantInterceptor implements ReactiveInterceptor {

    private static final Object TENANT_KEY = new Object();

    private final String field;
    private final Function<ContextView, ?> resolver;

    public ReactiveTenantInterceptor(String field) {
        this(field, context -> context.getOrDefault(TENANT_KEY, null));
    }

    /** resolver 可对接应用已有的 Context 键，必须是非阻塞的。 */
    public ReactiveTenantInterceptor(String field, Function<ContextView, ?> resolver) {
        this.field = Objects.requireNonNull(field, "field");
        this.resolver = Objects.requireNonNull(resolver, "resolver");
    }

    public static Function<Context, Context> tenant(Object id) {
        Objects.requireNonNull(id, "id");
        return context -> context.put(TENANT_KEY, id);
    }

    @Override
    public void before(ReactiveOperation operation, ContextView context) {
        Object id = resolver.apply(context);
        if (!valid(id)) {
            throw new IllegalStateException("缺少有效租户标识，拒绝访问 " + operation.getCollection());
        }
        operation.requireField(field, id);
    }

    private static boolean valid(Object id) {
        return id instanceof String && !((String) id).trim().isEmpty()
                || id instanceof ObjectId || id instanceof Integer || id instanceof Long;
    }
}
