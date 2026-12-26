---
name: mongoplus
description: 解答 MongoPlus 2.2.0 文档与 API 问题，在 Java 项目中编写、排查和验证 MongoPlus 代码。适用于实体映射、Lambda 查询与更新、聚合、索引、事务、扩展及 Spring Boot、Solon 接入。项目仅使用 MongoDB Driver、Spring Data 或 MyBatis-Plus 时，不主动切换到 MongoPlus。
---

# MongoPlus 2.2.0

## 先选入口，再写条件

1. 有实体、有对应重载时，**始终优先使用实体 getter 的方法引用**。例如 `new QueryWrapper<Order>().eq(Order::getId, id)`。第一个参数选字段，第二个参数给比较值。不要省略值，也不要把实例方法写成静态调用。
2. **优先用 Wrapper 的专用方法**。读条件用 `QueryWrapper<T>` 的 `eq`、`in`、`gte`、`or`、`elemMatch` 等，写入和条件删除用 `UpdateWrapper<T>` 或已有的绑定链。聚合筛选同样先用 `.match(new QueryWrapper<Order>().eq(Order::getState, state))`。排序、投影、去重、更新目标、分组和连接字段也按此规则选重载。
3. 子对象路径先看 `FieldChain.of(...).then(...)`。数组内的 `elemMatch` 用元素类型自己的 getter。字段有别名时仍用 Java getter。只有动态字段、无实体的 Document、没有可用 getter 或重载时才用物理字段名，仍先选 Wrapper 专用方法。输出别名、常量和 `$$` 变量保留其实际语义。
4. 只有专用方法无法表达目标 BSON 或必须组合外部 BSON 时，才考虑 `Filters`、`QueryWrapper.custom` 等，并说明具体缺口。不要用它们拼普通条件。确需直接调用 Driver 时交代实体转换、路由、隔离和会话边界。
5. 沿用项目的声明类型。`MongoMapper<T>` 可以接收 Wrapper，`IRepository<T>` 和 `IService<T>` 还提供绑定执行链。`BaseMapper` 不带泛型。没有独立的 `LambdaQueryWrapper` 类。不要拿其他库的同名方法补空缺。

## 回答与核对

文档问答先给能解决问题的代码或配置，再解释参数、结果和容易出错的条件。按需附具体专题或源码位置。若用户只问用法，无需运行维护脚本。用户提供版本或实体时沿用其上下文，缺少会改变答案的信息再追问。

索引对应[2.2.0 工作树](audit/coverage-report.md)。项目开发先核对实际依赖和已有调用。其他版本按其源码或 JAR 查证，不要混用 2.X 和 2.2.0 的签名。区分未绑定的条件构造器、执行方法和返回值。常用条件见[查询示例](references/query.md)，其他任务按下表选择专题。

## 按业务意图加载专题

只加载当前任务所需主题；不知道能力名称时搜索[完整能力目录](capabilities.md)。用户提到任意注解，先在[全部注解目录](annotations/index.md)查完整import、作用域、全部属性默认值、注册条件和限制，包含Search/Vector容器及嵌套配置。

| 需求或检索词 | 专题 |
|---|---|
| 接入、Boot 3/4、Solon、BOM、Mapper扫描 | [集成](references/integration.md) |
| 保存、分页、去重 distinct、整条替换 replace、findOneAndReplace、bulkWrite | [CRUD](references/crud.md) |
| 筛选、Lambda、嵌套数组、正则、投影、文本、地理、位运算 | [查询](references/query.md) |
| 原子更新、数组更新、乐观锁、重试、防空条件 | [更新](references/update.md) |
| 按客户汇总金额、group、lookup、facet、union、bucket、窗口 | [聚合](references/aggregation.md) |
| 日期、数组、数学、条件、类型转换、N值累加器 | [表达式](references/expressions.md) |
| ID、字段别名、枚举、类型、TypeHandler、Strategy、填充、DBRef、额外字段、字典回写 | [映射](references/mapping.md) |
| 加密、解密、脱敏、非空/可空提示 | [字段处理](references/field-security.md) |
| 敏感词、黑白名单、局部/全局审核 | [敏感词模块](references/sensitive-word.md) |
| 数据权限、环绕执行、短路、拦截顺序 | [拦截器](references/interceptors.md) |
| Handler、Codec、Aware、注册及生命周期 | [扩展体系](references/extensions.md) |
| 命令告警、数据变动记录、异步镜像、持续同步 | [监听与同步](references/events.md) |
| 多源、动态集合、读偏好、声明式/编程式事务 | [事务与路由](references/transactions-routing.md) |
| 数据源分片、分片Starter、多资源事务 | [分片模块](references/sharding.md) |
| 租户、逻辑删除、忽略及恢复 | [隔离](references/isolation.md) |
| 唯一、TTL、复合、地理、哈希、传统text、手工管理 | [普通索引](references/indexes.md) |
| Search、向量索引、HNSW、量化、分析器、状态与冲突 | [Search/Vector](references/search-vector.md) |
| 时序数据、bucket、集合保留期 | [时序集合](references/timeseries.md) |
| 导出、恢复、GridFS文件 | [备份与文件](references/backup-gridfs.md) |
| 命令日志、shell、log-async、URI、连接池、TLS、配置加密 | [配置](references/configuration.md) |
| Change Streams、框架缺少专用入口、Driver 边界 | [互操作](references/driver-interop.md) |
| 辅助类型、异常、低层public类型角色 | [辅助与公开边界](references/utilities.md) |
| 索引开发工具、旧能力索引 | [工具边界](references/tooling.md) |

精确重载、泛型和import按需查[API分族签名](references/api/index.md)，不要一次加载全部签名。源码缺失时可检查对应JAR的`javap`输出；不强制任何MCP、IDE、客户端私有工具或索引服务。

## 有歧义时验证

跟到最终 BSON 构造处，在获准的专用测试集合逐个执行有疑问的重载。用 Driver CommandListener 检查实发命令，聚合看完整 pipeline。用原生 MongoDB 命令对照，比较完整结果和最终数据。保留源码、文档和执行差异。未运行标 `NOT_RUN`，无法确定的契约标 `CONTRACT_UNRESOLVED`，避免猜测。详见[验证说明](references/verification.md)。
