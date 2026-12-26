package com.mongoplus.reactive.connection;

import com.mongodb.reactivestreams.client.ClientSession;
import com.mongodb.reactivestreams.client.MongoClient;
import com.mongodb.reactivestreams.client.MongoDatabase;

/**
 * 当前订阅的数据源和事务会话。仅在工厂的执行回调内使用，调用方无需关闭资源。
 *
 * @author anwen
 */
public final class ReactiveMongoConnection {

    private final String dataSource;
    private final MongoClient client;
    private final String database;
    private final ClientSession session;

    ReactiveMongoConnection(String dataSource, MongoClient client, String database, ClientSession session) {
        this.dataSource = dataSource;
        this.client = client;
        this.database = database;
        this.session = session;
    }

    /**
     * 获取当前数据源的注册名称。
     */
    public String getDataSource() {
        return dataSource;
    }

    /**
     * 获取当前数据源的默认数据库。
     */
    public MongoDatabase getDatabase() {
        return getDatabase(database);
    }

    /**
     * 从同一客户端获取指定数据库，保留原有数据源和会话。
     */
    public MongoDatabase getDatabase(String name) {
        return client.getDatabase(name);
    }

    /**
     * 获取当前事务的会话，非事务执行时返回 {@code null}。
     * 直接操作驱动时须显式调用接收此会话的重载。
     */
    public ClientSession getSession() {
        return session;
    }
}
