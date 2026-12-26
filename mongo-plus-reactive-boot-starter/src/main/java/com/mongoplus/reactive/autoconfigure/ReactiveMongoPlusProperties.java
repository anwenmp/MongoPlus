package com.mongoplus.reactive.autoconfigure;

import com.mongodb.ConnectionString;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.util.StringUtils;

/**
 * 响应式客户端配置，独立于同步 MongoPlus 的连接配置。
 */
@ConfigurationProperties(prefix = ReactiveMongoPlusProperties.PREFIX)
public class ReactiveMongoPlusProperties {

    static final String PREFIX = "mongo-plus.reactive";

    /** 关闭时跳过响应式自动配置和 Mapper 扫描。 */
    private boolean enabled = true;

    /** 创建响应式客户端的连接串。已有客户端 Bean 时优先复用该 Bean。 */
    private String uri;

    /** 默认数据库名。未指定时使用连接串中的数据库名。 */
    private String database;

    public boolean isEnabled() {
        return enabled;
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }

    public String getUri() {
        return uri;
    }

    public void setUri(String uri) {
        this.uri = uri;
    }

    public String getDatabase() {
        return database;
    }

    public void setDatabase(String database) {
        this.database = database;
    }

    String resolveDatabase() {
        if (StringUtils.hasText(database)) {
            return database;
        }
        if (StringUtils.hasText(uri)) {
            String uriDatabase = new ConnectionString(uri).getDatabase();
            if (StringUtils.hasText(uriDatabase)) {
                return uriDatabase;
            }
        }
        throw new IllegalArgumentException("请指定 mongo-plus.reactive.database 或在 mongo-plus.reactive.uri 中提供数据库名");
    }
}
