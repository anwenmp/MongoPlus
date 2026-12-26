# MongoPlus Reactive Streams

`mongo-plus-reactive` 使用 MongoDB Reactive Streams Driver 发出数据库请求。查询返回 `Flux<T>`，单条查询和写入返回 `Mono<T>`。只有订阅才执行命令。重复订阅会再次执行，包括写操作。

## 选用模块

| 使用环境 | 依赖 | 要求 |
| --- | --- | --- |
| 独立 Java 应用 | `com.mongoplus:mongo-plus-reactive` | JDK 8 起 |
| Spring Boot 3 或 4 | `com.mongoplus:mongo-plus-reactive-boot-starter` | JDK 17 起，已有 Spring Boot 应用 |

本分支沿用父工程版本。发布前可在仓库根目录把所需模块安装到本地 Maven 仓库。

```shell
mvn -pl mongo-plus-reactive-boot-starter -am "-Dmaven.javadoc.skip=true" "-Dgpg.skip=true" install
```

```xml
<dependency>
    <groupId>com.mongoplus</groupId>
    <artifactId>mongo-plus-reactive-boot-starter</artifactId>
    <version>2.2.0</version>
</dependency>
```

保留 `mongo-plus-core` 传递引入的 `mongodb-driver-sync`。现有 Wrapper 依赖同步类型初始化部分字段处理器。只使用响应式入口时，MongoPlus 不创建同步客户端。项目中已有 MongoDB 或 Reactor 版本管理时，请保持 `mongodb-driver-reactivestreams`、`mongodb-driver-sync`、`mongodb-driver-core` 和 `bson` 的版本一致。

## 独立应用

```java
import com.mongoplus.annotation.ID;
import com.mongoplus.annotation.collection.CollectionField;
import com.mongoplus.annotation.collection.CollectionName;
import com.mongoplus.reactive.ReactiveMongoPlus;
import com.mongoplus.reactive.mapper.ReactiveMongoMapper;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

@CollectionName("orders")
public class Order {
    @ID
    private String id;
    @CollectionField("total_cents")
    private Integer totalCents;

    public String getId() { return id; }
    public Integer getTotalCents() { return totalCents; }
    public void setTotalCents(Integer value) { this.totalCents = value; }
}
```

应用启动时创建一个可复用的入口，在应用退出且所有订阅结束后调用 `mongo.close()`。使用外部客户端时，关闭客户端由应用负责。

```java
ReactiveMongoPlus mongo = ReactiveMongoPlus.create(uri, "shop");
ReactiveMongoMapper<Order> orders = mongo.mapper(Order.class);
Flux<Order> result = orders.lambdaQuery()
        .gte(Order::getTotalCents, 1000)
        .orderByAsc(Order::getTotalCents)
        .list();
```

这条查询向 `orders` 发送 `{total_cents: {$gte: 1000}}`，按 `{total_cents: 1}` 排序。不要在返回发布者前关闭客户端。WebFlux 控制器可以直接返回结果。

已有客户端时，可用 `new ReactiveMongoPlus(new ReactiveMongoClientFactory(client, "shop"))`。这里的 `client` 必须是 `com.mongodb.reactivestreams.client.MongoClient`。同步的 `com.mongodb.client.MongoClient` 不能传入该构造器。两者可在同一个应用中各自注册，连接池和事务会话独立。

## Spring Boot

```yaml
mongo-plus:
  reactive:
    uri: ${MONGODB_URI}
    database: shop
```

已有 `com.mongodb.reactivestreams.client.MongoClient` Bean 时会复用它，可以仅配置数据库名。没有该 Bean 时，用 URI 创建由 Spring 管理的客户端。若 URI 包含库名，可省略 `database`。也可自行注册 `ReactiveMongoClientFactory` 或 `ReactiveMongoPlus`。`mongo-plus.reactive.enabled=false` 关闭本模块的自动装配和扫描。

```java
import com.mongoplus.reactive.annotation.ReactiveMongoMapperScan;
import com.mongoplus.reactive.mapper.ReactiveMongoMapper;
import org.springframework.context.annotation.Configuration;
import reactor.core.publisher.Flux;

@Configuration
@ReactiveMongoMapperScan(basePackageClasses = OrderMapper.class)
class OrderConfiguration {
}

interface OrderMapper extends ReactiveMongoMapper<Order> {
    default Flux<Order> above(int cents) {
        return lambdaQuery().gte(Order::getTotalCents, cents).list();
    }
}
```

用构造器注入 `OrderMapper`。接口可以声明 `default` 方法，未实现的自定义抽象方法不会自动生成查询。扫描器默认以接口全限定名注册 Bean。服务类可继承 `com.mongoplus.reactive.service.ReactiveService<Order>`，在构造器中调用 `super(orderMapper)`。

Boot 自带的 MongoDB 自动配置独立生效。在纯响应式应用中，若希望避免 Boot 因同步驱动在类路径上而创建额外连接池，可通过 `spring.autoconfigure.exclude` 排除对应的同步配置。混合应用需要同步客户端时应保留它。

| Boot | 同步自动配置类 |
| --- | --- |
| 3 | `org.springframework.boot.autoconfigure.mongo.MongoAutoConfiguration` |
| 4（引入 `spring-boot-mongodb` 时） | `org.springframework.boot.mongodb.autoconfigure.MongoAutoConfiguration` |

## 读写和聚合

```java
// 三个示例各自独立，id 是待更新订单的主键。
Order row = new Order();
row.setTotalCents(1200);
Mono<Order> saved = orders.save(row).then(Mono.defer(() -> orders.getById(row.getId())));

Mono<Boolean> raised = orders.lambdaUpdate()
        .eq(Order::getId, id)
        .set(Order::getTotalCents, 1500)
        .updateOne();

Flux<org.bson.Document> top = orders.lambdaAggregate()
        .sortDesc(Order::getTotalCents)
        .limit(10)
        .list(org.bson.Document.class);
```

- 使用无绑定 `QueryWrapper`、`UpdateWrapper` 和 `AggregateWrapper`，或用上面的绑定链。为每个查询创建独立的 Wrapper。在订阅结束前不要改动参数、实体或链。
- `one` 和 `getById` 在无结果时完成为空。`list` 逐条映射，`find(query, Order.class, skip, limit, batchSize)` 分别控制偏移、总数和驱动批次，传 0 采用默认值。`distinct` 使用驱动的返回类型，响应式流不会发出 Java null。
- `page(query, pageNum, pageSize)` 从第 1 页开始，先计数再串行读取一页，无事务时两个命令可看到不同时间点的数据。需要稳定分页时请添加唯一排序键。
- `save` 在订阅时生成并回填 ID。`saveBatch(source, batchSize)` 对 Publisher 分批、串行写入并返回已确认的条数。未开启事务时，后续异常或取消不会撤销先前的写入。不要对未确认结果的写操作盲目重试。
- `update` 和 `remove` 会操作所有匹配文档。传入没有筛选条件的 Wrapper 会作用于整个可见集合。需要匹配数和修改数时用 `updateMany` 或 `updateFirst`。`replace` 按整条文档替换，旧文档中未提供的普通字段会被移除。
- 只读聚合不接受 `$merge` 或 `$out`。用 `mongo.mapper(Document.class, "orders")` 绑定原生文档时无法推断实体上的逻辑删除、版本等注解。需要注解保护的投影请通过实体 Mapper 的 `list(query, Document.class)` 查询。

## 多源和事务

```java
import com.mongoplus.reactive.connection.ReactiveMongoClientFactory;

ReactiveMongoClientFactory factory = new ReactiveMongoClientFactory(primaryClient, "shop");
factory.register("west", westClient, "shop_west");
ReactiveMongoPlus mongo = new ReactiveMongoPlus(factory);
ReactiveMongoMapper<Order> orders = mongo.mapper(Order.class);

Mono<Boolean> work = orders.save(first).then(orders.save(second));
Mono<Boolean> committed = mongo.withDataSource("west", mongo.inTransaction(work));
```

路由和会话随 Reactor Context 传播。可用 `@MongoDs("west")` 固定实体数据源，`@CollectionName(database = "archive", value = "orders")` 指定库名。事务请在外层选好数据源，再创建事务，内部切换客户端或数据源会报错并标记回滚。事务要求 MongoDB 副本集或分片集群，同一事务内用 `then`、`flatMap` 或 `concatMap` 串行操作，避免并行访问会话。

`Mono` 成功提交后才交付结果。`Flux` 会先逐项交付结果，只有正常完成才代表提交成功。异常或提前取消会回滚。嵌套事务复用会话，内层异常被捕获后外层仍只能回滚。事务回滚不恢复已回填到 Java 对象的 ID 和版本。

Boot 应用可在配置类上加 `@EnableReactiveMongoTransactions`，在服务的公开方法上加 `@ReactiveMongoTransactional`。两个注解均位于 `com.mongoplus.reactive.annotation`。方法必须返回 `Mono` 或 `Flux`，实现会在订阅时通过 Spring 代理执行。对象内部自调用不会经过代理。请勿混用同步事务注解。

批量导入可以把上游的 `Flux<Order>` 直接交给 Mapper。以下示例每批最多写入 200 条，只有在整个事务提交后才发出总数。请根据文档大小和事务持续时间控制上游总量。

```java
Mono<Long> imported = mongo.inTransaction(orders.saveBatch(source, 200));
```

## 租户、逻辑删除和乐观锁

```java
import com.mongoplus.reactive.interceptor.ReactiveTenantInterceptor;
import com.mongoplus.reactive.mapping.ReactiveEntityMapper;
import java.util.Collections;

ReactiveMongoPlus scoped = new ReactiveMongoPlus(factory, new ReactiveEntityMapper(),
        Collections.singletonList(new ReactiveTenantInterceptor("tenant_id")));
Flux<Order> visible = scoped.mapper(Order.class).list()
        .contextWrite(ReactiveTenantInterceptor.tenant("north"));
```

- 在 Boot 中可将 `ReactiveTenantInterceptor` 声明为 Bean。租户值应来自已验证的应用上下文。缺少有效标识时拒绝执行，插入自动补齐租户，更新无法改写租户字段。受限操作使用 `simple` 排序规则，并排除隔离字段为数组的文档。可实现 `ReactiveInterceptor` 在订阅时追加过滤条件。回调必须线程安全且不能阻塞。
- `@CollectionLogic` 自动开启当前实体的逻辑删除。默认未删除和已删除值为 0 和 1，按 Integer、Long、Boolean 或 String 字段类型转换。插入会补齐未删除值，历史文档缺少该字段时不会被匹配。`@IgnoreLogic` 仅支持实体级静态声明。作用于租户或逻辑删除的聚合拒绝跨集合和无法保证隔离的阶段，包括 `$lookup`、`$unionWith` 和嵌套在 `$facet` 中的跨集合查询。
- `@Version` 支持 int、long 及其包装类型。插入时缺失版本默认值为 0。`updateById` 和 `replace` 按旧版本匹配，成功后回填递增值。版本冲突返回 false。版本实体不支持无版本条件的 Wrapper 更新和 upsert。
- 受限写入不接受 upsert 或非 `simple` 排序规则。直接操作 Driver 或不带实体元数据的其他 Mapper 并不会自动套用实体规则。需要强制隔离时还应在应用层限制这些入口。

## 映射和兼容边界

支持普通可构造实体、继承字段、嵌套对象、泛型集合、字段别名、`@EnumValue`、`@CollectionField(typeHandler=...)` 和显式 BSON 类型。投影未选中的字段保留构造时默认值，显式 null 则覆盖引用类型的默认值。

主键查询优先使用 `getById`。与 core 的实体写入一致，`@ID` 的 24 位十六进制字符串按 ObjectId 存储。另指定非 `_id` 别名需要 `saveField=true`。Lambda 条件优先使用别名，如果别名也存 ObjectId，可用 `@CollectionField(value="legacy", isObjectId=true)`。关闭 core 的 `autoConvertObjectId` 后，Wrapper 不再自动转换查询中的字符串，此时可显式传入 ObjectId。

Lambda 字段沿用 core 的 `SFunction` 解析规则。布尔属性 `active` 可使用 `.eq(User::getActive, true)` 或 `.eq("active", true)`。当前 core 会把 `User::isActive` 解析成 `ctive`，可能导致字段查找失败。显式指定名称时请填写实际 BSON 字段名。

带 `sort` 的单条更新与替换需要驱动和服务端同时支持。实测 MongoDB 8.0.16 会按照指定排序选择文档，7.0.24 会返回错误码 40415，Mapper 会传递这个错误。Driver 4.4.2 和 4.9.1 没有该选项。使用 `Document` 作为写入的索引提示时，Mapper 会按集合的编码规则将其转换为 BSON，兼容旧版驱动。

Driver 4.4.2 缺少部分写入选项，例如 `DeleteOptions.let`。这个版本的聚合 `comment` 只能传字符串或 `BsonString`，传入结构化 BSON 会在发送命令前收到 `UnsupportedOperationException`。

默认使用本地 ObjectId、UUID 或 ULID 生成。`ASSIGN_ID` 需提供非阻塞的 `IdentifierGenerator`。自动增长 ID 请预先赋值。同步 Mapper 的执行拦截器和事务不会自动迁移。对于 DBRef、动态命名处理器、字段加密、脱敏、自动填充等未接入的能力，当前版本会明确拒绝相关映射。自定义转换器和已有 Wrapper 条件处理器请使用非阻塞实现。

## 运行测试

默认 `mvn test` 运行离线测试。以下命令增加真实事务、取消、命令对照和容器测试。请将示例 URI 替换为独立测试副本集。测试创建随机命名的数据库并在结束时清理，所用账号需具备相应权限。

```shell
mvn -pl mongo-plus-reactive-boot-starter -am "-Dmongoplus.reactive.test.uri=mongodb://127.0.0.1:27017/?replicaSet=rs0" test
mvn -pl mongo-plus-reactive-boot-starter -am -Preactive-boot4 "-Dmongoplus.reactive.test.uri=mongodb://127.0.0.1:27017/?replicaSet=rs0" test
```
