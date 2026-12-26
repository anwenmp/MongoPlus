package com.mongoplus.reactive.interceptor;

import reactor.util.context.ContextView;

/**
 * 每次订阅时，在确定数据源、执行数据库命令之前调用。实现必须线程安全，且不能阻塞。
 * 通过 {@link ReactiveOperation#and} 追加条件，或抛出异常拒绝操作。
 */
@FunctionalInterface
public interface ReactiveInterceptor {

    void before(ReactiveOperation operation, ContextView context);
}
