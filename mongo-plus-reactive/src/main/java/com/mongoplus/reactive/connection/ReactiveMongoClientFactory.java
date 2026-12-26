package com.mongoplus.reactive.connection;

import com.mongodb.MongoNamespace;
import com.mongodb.reactivestreams.client.ClientSession;
import com.mongodb.reactivestreams.client.MongoClient;
import com.mongodb.reactivestreams.client.MongoClients;
import com.mongoplus.constant.DataSourceConstant;
import org.reactivestreams.Publisher;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import reactor.util.context.ContextView;

import java.util.Map;
import java.util.Objects;
import java.util.concurrent.CancellationException;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Function;

/**
 * 响应式 MongoDB 客户端工厂。数据源选择和事务会话随订阅的 Reactor Context 传播。
 * 同一事务内的操作应串行执行，避免并发访问同一个会话。
 *
 * @author anwen
 */
public final class ReactiveMongoClientFactory implements AutoCloseable {

    // 路由按工厂隔离，事务键跨工厂共享，以便识别并拒绝跨客户端操作。
    private static final Object TRANSACTION_KEY = new Object();
    private final Object dataSourceKey = new Object();
    private final Map<String, DataSource> sources = new ConcurrentHashMap<>();
    private final MongoClient ownedClient;
    private volatile boolean closed;

    /**
     * 以外部客户端注册默认数据源 master。客户端由调用方关闭。
     */
    public ReactiveMongoClientFactory(MongoClient client, String database) {
        this(client, database, false);
    }

    private ReactiveMongoClientFactory(MongoClient client, String database, boolean owned) {
        ownedClient = owned ? client : null;
        register(DataSourceConstant.DEFAULT_DATASOURCE, client, database);
    }

    /**
     * 为默认数据源 master 创建客户端，关闭工厂时一并关闭此客户端。
     */
    public static ReactiveMongoClientFactory create(String uri, String database) {
        MongoNamespace.checkDatabaseNameValidity(database);
        return new ReactiveMongoClientFactory(MongoClients.create(uri), database, true);
    }

    /**
     * 注册命名数据源，返回当前工厂。名称必须非空且唯一，客户端仍由调用方关闭。
     */
    public synchronized ReactiveMongoClientFactory register(String name, MongoClient client, String database) {
        ensureOpen();
        if (name == null || name.trim().isEmpty()) {
            throw new IllegalArgumentException("Data source name must not be blank");
        }
        Objects.requireNonNull(client, "client");
        MongoNamespace.checkDatabaseNameValidity(database);
        if (sources.putIfAbsent(name, new DataSource(name, client, database)) != null) {
            throw new IllegalArgumentException("Data source already registered: " + name);
        }
        return this;
    }

    /**
     * 每次订阅时解析当前数据源及会话，按下游的请求量转发回调返回的结果。
     */
    public <T> Flux<T> execute(Function<ReactiveMongoConnection, ? extends Publisher<T>> action) {
        Objects.requireNonNull(action, "action");
        return Flux.deferContextual(context -> {
            DataSource source = resolve(context, currentName(context));
            Transaction transaction = context.getOrDefault(TRANSACTION_KEY, null);
            ClientSession session = transaction == null ? null : transaction.session;
            return action.apply(new ReactiveMongoConnection(source.name, source.client, source.database, session));
        });
    }

    /**
     * 在 work 的订阅范围内切换数据源。事务中只能指定该事务启动时的数据源。
     */
    public <T> Flux<T> withDataSource(String name, Publisher<T> work) {
        Objects.requireNonNull(name, "name");
        Objects.requireNonNull(work, "work");
        return Flux.deferContextual(context -> {
            resolve(context, name);
            return Flux.from(work).contextWrite(ctx -> ctx.put(dataSourceKey, name));
        });
    }

    /**
     * 在指定数据源上执行单值或空序列。
     */
    public <T> Mono<T> withDataSource(String name, Mono<T> work) {
        return withDataSource(name, (Publisher<T>) work).singleOrEmpty();
    }

    /**
     * 为每次订阅启动事务。正常完成时提交，异常或提前取消时回滚。
     * 嵌套调用加入当前事务，内层出错或取消时整个事务只能回滚。
     * 元素会逐个传递，最外层序列正常完成才表示提交成功。
     */
    public <T> Flux<T> inTransaction(Publisher<T> work) {
        Objects.requireNonNull(work, "work");
        return Flux.deferContextual(context -> {
            DataSource source = resolve(context, currentName(context));
            Transaction current = context.getOrDefault(TRANSACTION_KEY, null);
            if (current != null) {
                return Flux.from(work)
                        .doOnError(current::markRollbackOnly)
                        .doOnCancel(() -> current.markRollbackOnly(new CancellationException()));
            }
            Mono<ClientSession> session = Mono.from(source.client.startSession())
                    .switchIfEmpty(Mono.error(() -> new IllegalStateException("MongoDB session unavailable")))
                    .doOnDiscard(ClientSession.class, ClientSession::close);
            return Flux.usingWhen(session.map(value -> new Transaction(source, value)),
                    transaction -> transaction.start(work),
                    Transaction::commit, Transaction::rollback, Transaction::abort);
        });
    }

    /**
     * 在事务中执行单值或空序列。最外层事务提交成功后才传递结果。
     */
    public <T> Mono<T> inTransaction(Mono<T> work) {
        return inTransaction((Publisher<T>) work).singleOrEmpty();
    }

    private String currentName(ContextView context) {
        return context.getOrDefault(dataSourceKey, DataSourceConstant.DEFAULT_DATASOURCE);
    }

    private DataSource resolve(ContextView context, String name) {
        ensureOpen();
        DataSource source = sources.get(name);
        Transaction current = context.getOrDefault(TRANSACTION_KEY, null);
        if (current != null && current.source != source) {
            IllegalStateException error = new IllegalStateException(
                    "Cannot switch data source in a MongoDB transaction");
            current.markRollbackOnly(error);
            throw error;
        }
        if (source == null) {
            throw new IllegalArgumentException("Unknown data source: " + name);
        }
        return source;
    }

    private void ensureOpen() {
        if (closed) {
            throw new IllegalStateException("ReactiveMongoClientFactory is closed");
        }
    }

    /**
     * 停止接收新操作，仅关闭通过 {@link #create(String, String)} 创建的客户端。可重复调用。
     */
    @Override
    public synchronized void close() {
        if (!closed) {
            closed = true;
            sources.clear();
            if (ownedClient != null) {
                ownedClient.close();
            }
        }
    }

    private static final class DataSource {

        private final String name;
        private final MongoClient client;
        private final String database;

        private DataSource(String name, MongoClient client, String database) {
            this.name = name;
            this.client = client;
            this.database = database;
        }
    }

    private static final class Transaction {

        private final DataSource source;
        private final ClientSession session;
        private final AtomicReference<Throwable> rollbackCause = new AtomicReference<>();

        private Transaction(DataSource source, ClientSession session) {
            this.source = source;
            this.session = session;
        }

        private <T> Flux<T> start(Publisher<T> work) {
            // 在 usingWhen 持有会话后启动事务，保证启动失败时也能关闭会话。
            session.startTransaction();
            return Flux.from(work).contextWrite(ctx -> ctx.put(TRANSACTION_KEY, this))
                    .doOnComplete(() -> {
                        Throwable cause = rollbackCause.get();
                        if (cause != null) {
                            throw new IllegalStateException("MongoDB transaction marked rollback-only", cause);
                        }
                    });
        }

        private void markRollbackOnly(Throwable cause) {
            rollbackCause.compareAndSet(null, cause);
        }

        private Mono<Void> commit() {
            return Mono.defer(() -> Mono.from(session.commitTransaction())).doOnTerminate(session::close);
        }

        private Mono<Void> abort() {
            return Mono.defer(() -> session.hasActiveTransaction()
                    ? Mono.from(session.abortTransaction()) : Mono.<Void>empty()).doOnTerminate(session::close);
        }

        private Mono<Void> rollback(Throwable cause) {
            // 保留原始业务异常，使驱动错误类型及其标签仍可供上游判断。
            return abort().onErrorResume(cleanup -> {
                if (cause != cleanup) {
                    cause.addSuppressed(cleanup);
                }
                return Mono.empty();
            });
        }
    }
}
