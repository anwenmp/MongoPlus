# 注解：integration

[完整目录](index.md)。各属性来自本次JDK AST解析，`必填`表示没有Java默认值。源码说明与运行状态分开记录。

本页：Mongo、MongoMapperScan。

## Mongo

`import com.mongoplus.annotation.mapper.Mongo;`

- 作用域：`@Target(ElementType.TYPE)`；保留策略：RUNTIME；不可重复（未声明Repeatable）。
- 实际用途：标记需创建MongoMapper代理的接口。
- 生效条件：Boot 的 @Mongo 由 mongo-plus-boot 提供，配合 @MongoMapperScan。Solon 插件另有同包名的 @Mongo，使用 @Inject 注入。
- 限制与常见错误：不是Spring Data @Document或MyBatis @Mapper；继承MongoMapper<T>并正确解析泛型。
- 状态：`SOURCE_VERIFIED`；下例展示注解声明，容器和运行行为需[单独验证](../references/verification.md)。

无成员属性（标记注解）。

```java
import com.mongoplus.annotation.mapper.Mongo;

@Mongo public interface MongoExample extends com.mongoplus.mapper.MongoMapper<MongoExample.Entity> { class Entity {} }
```

依据：`mongo-plus-boot/src/main/java/com/mongoplus/annotation/mapper/Mongo.java:10`；`mongo-plus-solon-plugin/src/main/java/com/mongoplus/annotation/mapper/Mongo.java:9`。后续实现与注册见[专题](../references/integration.md)。

## MongoMapperScan

`import com.mongoplus.annotation.MongoMapperScan;`

- 作用域：`@Target(ElementType.TYPE)`；保留策略：RUNTIME；不可重复（未声明Repeatable）。
- 实际用途：为Boot应用扫描MongoMapper接口并注册FactoryBean。
- 生效条件：引入对应Boot3或Boot4 Starter，配置扫描包。
- 限制与常见错误：声明来自公共 mongo-plus-boot 模块，Boot 3 和 4 选对应的 Starter。Solon 由插件处理注入。
- 状态：`SOURCE_VERIFIED`；下例展示注解声明，容器和运行行为需[单独验证](../references/verification.md)。

| 属性 | 类型 | 默认值 | 源码注释摘要（不是运行证明） |
|---|---|---|---|
| `value` | `String[]` | `{}` | 扫描路径 |

```java
import com.mongoplus.annotation.MongoMapperScan;

@MongoMapperScan("example.mapper") public class MongoMapperScanExample {}
```

依据：`mongo-plus-boot/src/main/java/com/mongoplus/annotation/MongoMapperScan.java:12`。后续实现与注册见[专题](../references/integration.md)。
