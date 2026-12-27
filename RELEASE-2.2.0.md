# MongoPlus 2.2.0 更新公告

各位开发者，MongoPlus 2.2.0 来了！

这次更新带来了 **MongoDB Search 和向量索引注解**。大家可以直接在实体上定义搜索索引，用 `distinct` 查询去重后的字段值，也可以在一次原子操作中查找并删除或替换一条文档。

**使用逻辑删除、多租户、乐观锁或 Spring 事务的项目，建议优先升级。** 本次修复了 `removeOne()` 可能影响多条记录、批量写入遗漏租户条件、版本号自增覆盖业务 `$inc`，以及嵌套事务中内层失败后外层仍可能提交等问题。

## 版本亮点

### 在实体上声明全文搜索和向量索引

做商品搜索时，可以用 `@MongoSearchIndex` 为商品名称配置分词、自动补全和同义词，用 `@MongoVectorIndex` 为商品向量指定维度、相似度和过滤字段。同一个实体可以声明多个索引。

开启自动建索引后，MongoPlus 会检查已有的 Search 和向量索引，只创建缺失项。遇到同名冲突会提示处理，保留已有索引。使用前请确认数据库支持相应功能，并等待索引构建完成。

### 新增四个常用读写方法

| 新方法 | 适用场景 |
| --- | --- |
| `distinct` | 查询本月有订单的城市，每个城市只返回一次。 |
| `findOneAndRemove` | 按优先级取出并删除一条待处理任务，返回删除前的文档。 |
| `replace` | 用一份完整的新文档替换匹配的一条记录，返回实际修改数。 |
| `findOneAndReplace` | 原子替换一条记录，默认返回旧文档，也可指定返回新文档。 |

`findOneAndRemove` 执行**物理删除**。两种替换方法都会移除新文档中未提供的普通字段，只想改动部分字段时请继续用 `update`。

### 读取动态字段，回填字典名称

同一个集合里的文档字段不完全一致时，可以用 `@ExtraFields` 将实体中未声明的字段收进一个 Map。需要根据订单状态码显示状态名称时，用 `@FieldBind` 指定目标属性，注册字典处理器后，读取订单就能同时拿到状态名称。

### 在日志里查看 mongosh 命令

常用查询、聚合和写入操作可以直接输出带数据库名的 mongosh 语句，支持异步打印。查询结果按游标批次显示条数，更新统计也会计入 upsert 新增的记录。

### MongoPlus Skill 和官网 AI 助手已上线

**MongoPlus Skill** 为 AI 编程助手提供 2.2.0 的 API 签名、配置说明和 Java 示例。点击官网首页的 [SKILL](https://mongoplus.com/skill.html)，可以复制安装指令或下载技能包。安装后，编程助手就能结合项目中的实体和 Mapper 帮你写查询、做聚合、排查字段映射问题。

> 用项目里的 `Order` 实体和 `OrderMapper` 写一段聚合查询，按客户汇总本月已支付的订单金额，列出消费最多的 10 位客户。

**官网 AI 助手** 会结合当前文档的版本和章节回答问题。点击[官网](https://mongoplus.com/)顶部的「AI 助手」或页面右侧的悬浮按钮，就能在当前页提问、继续追问、复制示例代码，还可以点击出处查看文档原文。

> `findOneAndReplace` 默认返回替换前还是替换后的文档？如果想拿到替换后的文档，Java 代码该怎么写？

## 从 2.1.9 升级

请将项目中的 MongoPlus 依赖或 `mongo-plus-bom` 统一升级至 **`2.2.0`**。Spring Boot 3 和 4 继续使用各自的 Starter，共用模块按 Java 17 编译，Core 仍按 Java 8 编译。

**Spring Boot 项目请留意日志配置变化。** 如果原来用 `mongo-plus.log: true` 开启命令日志，请移除这个布尔开关和旧的 `pretty`、`format` 配置，改用以下写法。

```yaml
logging:
  level:
    com.mongoplus.mapper: DEBUG

mongo-plus:
  log:
    shell: true       # 输出 mongosh 语句
    log-async: false  # 设为 true 可异步打印
    log-order: 0      # 原 mongo-plus.log-order
```

自定义 Mapper、Wrapper、拦截器或字段处理器的项目，请对照文末的接口变更调整并重新编译。

## 完整更新清单

### 新增功能与改进

#### 查询、写入与聚合

- `distinct` 支持字符串字段名、Getter 引用和条件过滤，可用 `Class` 或 `TypeReference` 指定结果类型，支持标量、数组、嵌套文档和空值。
- `findOneAndRemove` 可通过 `BaseMapper` 或查询链调用，沿用 Wrapper 的排序和投影，支持通过 `Consumer<FindOneAndDeleteOptions>` 进一步调整，未命中时返回 `null`。
- `replace` 支持 `ReplaceOptions`，返回 `modifiedCount`。匹配但内容未变或通过 upsert 插入时，修改数可能为 0。
- `findOneAndReplace` 支持指定返回类型和 `ReturnDocument.AFTER`。未传选项时沿用 Wrapper 的排序与投影，显式传入 `FindOneAndReplaceOptions` 时以该选项为准。
- 去重和替换操作接入租户与逻辑删除过滤。替换操作排除替换文档中的 `_id`，补齐租户及逻辑删除标记，支持乐观锁、冲突重试、变更记录和异步多写。
- Mapper 代理支持接口中的 Java `default` 方法，可在接口中组合通用 CRUD 操作。代理会缓存调用方法，并传递原始业务异常。
- 新增统一的 `Wrapper<T>` 和 `ConditionModel`。查询、更新、聚合 `match` 及 `elemMatch` 可复用条件，`Wrappers.lambdaQuery` 和 `lambdaUpdate` 可传入实体类型。
- `regex`、`like`、`likeLeft`、`likeRight` 支持通过 `RegexOptions` 指定正则模式，默认仍忽略大小写。`type`、`size` 和位掩码查询补充带条件开关的重载。
- 新增 `Filters.fields` 合并不同顶层字段的条件，遇到重复字段或空输入会报错。
- 新增 `sortSpecification(Bson)`，由框架补齐 `$sort` 阶段。`unionWith(集合名)` 统一通过 Driver 构造空子管道。
- `AggregateOperator` 新增 `literal`、`eq/ne/gt/gte/lt/lte`、`and/or/not`、`subtract/divide` 和 `concatArraysExpressions`。
- `Accumulators.top` 支持用 Getter 指定输出表达式，`mergeObjects` 支持按顺序合并多个 Getter 对应的对象后再分组累加。

#### 索引、映射与扩展

- Search 索引支持静态与动态映射、自定义类型集、多类型字段、字段排除、嵌套文档及对象数组。可通过 `@MongoSearchField` 等注解配置内置或自定义分析器、查询分析器、自动补全、同义词、预排序、存储源字段、分区及向量字段。
- 独立向量索引支持 `@MongoVectorField`、量化、HNSW 参数、Flat 索引、嵌套根路径和存储源字段。向量查询可通过 `AggregateWrapper.custom(Bson)` 传入 `$vectorSearch` 阶段。
- Spring Boot 中通过 `mongo-plus.configuration.auto-create-index=true` 开启自动建索引，默认关闭。所有实体完成本地校验后，普通索引和搜索索引分别创建。已有搜索索引会核对类型、定义、预排序顺序及构建状态。
- `@ExtraFields` 支持指定忽略字段、Map 实现和下划线转驼峰，`ExtraFieldsHolder` 支持按类型取值及自定义转换。
- `@FieldBind(type, target)` 配合 `FieldBindHandler` 和 `DataBindHandler` 实现读取时的字段绑定。
- 新增 `FieldHandlerChain`，可批量注册处理器，按 `order()` 升序传递处理结果。`HandlerCache.addReadHandler` 支持追加读取处理器，Boot 3 Starter 可自动收集 `ReadHandler` Bean。
- `MongoPlusDocument` 新增 `getId()` 和 `putIsNotNullByEnum`，分别用于获取 ObjectId 主键和写入非空枚举名。

#### 事务、连接与日志

- Spring 下的 `@MongoTransactional` 接入 `PlatformTransactionManager`，采用 `REQUIRED` 传播方式，保留原有事务选项和异常回滚规则。事务管理器支持挂起、恢复及超时检查，覆盖数据库操作、延迟迭代、游标翻批和提交前检查。
- 支持通过 `mongo-plus.data.mongodb.srv=true` 构造 `mongodb+srv://` 连接地址，由 DNS 发现节点及端口。完整 URI 配置优先。
- 纯 Java 项目可通过 `Configuration` 复用已有 MongoClient、注册命名数据源和获取数据源管理器。补充 Codec、简单类型、转换器、注解处理器、字段命名、空值、ObjectId、自增集合、密钥、Banner 和监听器顺序配置。
- `MongoShellConverter` 支持查询、聚合、增删改、去重、计数、`findAndModify` 和索引管理等命令。部分复杂命令回退到 `runCommand`，依赖原会话或事务上下文的命令保留 BSON 日志。
- 命令和结果行数统一以 `Preparing`、`Total` 显示。异步日志在 Driver 回调结束前复制 BSON，避免缓冲区回收后日志内容丢失。新增 `getMore`、`distinct`、`count`、`findAndModify`、列举和创建索引的结果统计。

### 问题修复

#### 删除、乐观锁与多租户

- 修复无参 `removeOne()` 误走多条删除入口，以及单条逻辑删除被转为批量更新的问题。
- 修复逻辑删除直接强转 `DeleteOptions` 导致的异常。转换时保留排序规则和索引提示，并在驱动支持时分别传递 `comment` 和 `let`。
- 修复普通更新未遵守 `@IgnoreLogic`、单条及批量更新遗漏未删除条件、批量更新丢失原有选项的问题。
- 修复 `save`、`updateById` 等单条写入未触发乐观锁，以及版本号递增和业务 `$inc` 同时使用时出现类型转换异常或覆盖业务增量的问题（#21）。
- 修复最后一次重试成功仍触发失败回调的问题。替换时保留已有版本条件，正确识别命中但内容未变、upsert 成功却未返回旧文档的情况。
- 修复批量更新、管道更新、替换和删除遗漏租户过滤条件或丢失写入选项的问题，补齐管道更新空值判断及无条件 `count` 的租户过滤。
- 修复新旧拦截方法重复执行的问题，补齐快速计数的拦截策略。

#### 查询与更新

- 修复带条件开关的字符串字段 `lte` 误用 `$lt`、`nearSphere` 误走 `near` 及长整型位掩码查询报类型转换异常的问题。
- 修复 `not` 误用 `$expr`、单条件类型不匹配和多字段取反丢失条件的问题。多字段取反改用 `$nor`。补齐 `combine` 的子条件合并和正则 `$options` 传递。
- 修正 `expr(ConditionMetaObject)` 对字段引用与常量的处理，避免以 `$` 开头的字符串被识别为字段名。
- 修复 `Filters` 转为 `BasicDBObject` 时把 `$nin`、`$all` 写成 `$in`，以及 `custom(Bson)` 转换时可能改变 Int64 等 BSON 类型的问题。
- 修复 `Projection.display/none` 生成错误投影、`recentPageCount` 在末页附近统计不准的问题。事务内的快速计数改用当前会话执行 `countDocuments`。
- 修复实体配合 Wrapper 执行 `update`、`updateOne` 时遗漏自定义 BSON 条件，以及 `lambdaUpdateChain()` 返回类型不匹配的问题。
- 修正 `setOnInsert` 的操作符，避免更新已有文档时改写仅应在插入时设置的字段。
- 修复 `each`、`eachPosition`、`eachSlice`、`eachSort` 误生成 `$mergeObjects`，以及 `push` 逐项追加时多嵌套一层数组、选项传参错误和非 List 集合转换异常。

#### 聚合与索引

- 修复 `addFields`、`set` 部分 Getter 重载给输出字段名多加 `$`，以及 `$concatArrays` 追加数组时操作数结构错误的问题。
- 修复 `metaTextScore` 排序缺少 `$sort` 阶段和 `MongoMapper.one` 聚合查询忽略指定结果类型的问题。
- 修正 `firstN` 的 Getter 数组重载颠倒 `n` 与 `input`、`top/topN` 未将单个 Getter 转为字段引用、`mergeObjects` 可变参数构造错误及 `dateFromString` 丢失时区的问题。
- 修复聚合 `comment` 丢失 BSON 类型、字符串 `hint` 被强转为 BSON、`collation` 类型不匹配的问题。`collation(CollationStrength)` 补齐区域设置 `en`。
- 修复自动建索引时 SpEL 注解处理器尚未初始化的问题，确保动态集合名能正确解析。单字段索引优先使用显式名称，未指定时沿用映射字段名。
- 修复 `dropIndexes(collectionName)` 误走单索引删除入口。旧版 `SearchParseTemp` 改用正式解析器。`ignoreAbove` 默认省略，显式指定长度时必须为正整数。
- 修复时序集合指定自定义分桶参数时仍发送 `granularity`、清除 `metaField` 的问题。

#### 映射、ID 与字段处理

- 修复字段元数据长期持有实体引用、复用时读取旧值、并发扫描读到不完整字段列表和声明字段名与映射名缓存混用的问题。
- 修正单字母 Getter、无参 Getter、集合泛型元素及实体 Class 的解析。继承字段扫描跳过静态字段和编译器生成的字段，保留业务声明的同类型字段。
- 修复模块化 JDK 下访问平台类私有字段的反射异常，保留原始异常信息。枚举条件仅访问实际参与存储的 `@EnumValue` 字段。
- 修复复杂对象自动填充失败、简单类型未识别已注册父类、非 `ArrayList` 集合读取失败及嵌套集合层级和空元素丢失的问题。
- 修复 Date 转 Instant、GeoJSON `MultiLineString` 多条折线坐标解析及 `BsonUtil.asDocument` 类型转换错误。写入实体、Map、集合及数组时检测循环引用，避免无限递归。
- 修正 `Sequence` 对工作节点和数据中心编号的范围校验。Solon 未配置 `IdentifierGenerator` 时保留默认生成器，Core 初始化不再覆盖自定义 ID 生成处理器。
- 修复类型处理、字段加密、DBRef 和敏感词处理组合使用时覆盖前序结果的问题。局部敏感词检查优先执行，保留自定义词库。
- 修复 `@FieldEncrypt`、RSA 和 SM2 解密时误用公钥的问题。PBE 加解密统一使用 UTF-8，未指定密钥时使用全局密钥，并校验密文长度。

#### 事务、数据源与框架集成

- 补齐 Boot 4 事务依赖，修复已有其他事务管理器时 MongoPlus 事务管理器未自动注册的问题。
- 修复 Spring 与 Core 手动事务嵌套时回滚标记未传递、内层提前结束共享会话的问题，由外层统一提交或回滚。
- 提交前复查回滚标记和会话状态，避免错误触发提交成功回调。修复事务结束后会话未关闭和异常后上下文未恢复的问题。
- 修复 Boot 3/4 空端口解析异常、Boot 3 空认证库覆盖已有配置，以及配置解密后部分属性无法绑定或丢失来源信息的问题。Boot 3 仅在存在 MongoClient Bean 时启用客户端覆盖配置。
- 修复客户端重复初始化、外部客户端缺少默认数据源信息、线程切换数据源影响默认库初始化，以及重复构造 URI 时地址累加和凭证二次编码的问题。
- 修复分片默认写路由遗漏单条保存、更新、删除，以及异步多写切换线程后可能误写回源库的问题。
- 修复 Solon 租户和动态集合处理器未注册、自动创建索引和时序集合未按配置包扫描、字段配置热刷新不同步的问题。事务切面不再依赖客户端注入时机。
- 修复 JAR、含空格或特殊字符的路径下包扫描失败的问题。扫描使用线程上下文类加载器，避免提前初始化业务类。

#### 日志、备份与文件

- 修复更新命令缺少 `multi` 时的日志格式化异常、返回值类型变化时的行数统计异常，以及 Commons Logging 和 Log4j 2 部分重载漏打日志的问题。补齐 SRV 连接地址的账号密码脱敏。
- 修复单条和批量更新的变更记录中，过滤条件被更新内容覆盖的问题。审计写入后恢复原数据源，异常时清理线程上下文。
- 修复多页 JSON 备份文件末尾多出逗号导致解析失败，以及 GridFS 上传时将本地路径误作文件名的问题。

### 接口变更与依赖升级

- **框架集成**　Boot 3/4 Starter 共用 `mongo-plus-boot` 模块，通用配置模型移入 Core。`@Mongo` 的包名不变，改由 Boot 公共模块或 Solon 插件提供。仅引入 `mongo-plus-annotation` 的项目请补充相应集成依赖。
- **事务**　`mongo-plus.spring.transaction=true` 启用名为 `mongoPlusTransactionalManager` 的事务管理器。已有同名 Bean 时沿用该 Bean，未开启时 `@MongoTransactional` 仍可使用切面内置的管理器。
- **日志**　Solon 的日志属性仍绑定在 `mongo-plus` 下。纯 Java 项目可调用 `Configuration.log()` 开启命令日志，调用 `Configuration.log(false)` 时输出 BSON 格式。
- **条件构造**　多个方法的形参由 `QueryChainWrapper` 调整为 `Wrapper`，嵌套函数使用 `QueryWrapper`。`CompareCondition` 改为 `ConditionMetaObject`，`getCompareList()` 改为 `getConditionMetaObjects()`。
- **工具类**　原 `conditions.interfaces` 下的 `Projection`、`PushOptions`、`TextSearchOptions`、`ConditionOperators` 已弃用，分别改用 `model.Projection`、`options.PushOptions`、`options.TextSearchOptions`、`conditions.operation.ConditionOperators`。`Order` 移至 `model` 包。
- **数组更新**　`pullAll` 的 Getter 版本改用可变参数。原来传集合的调用请改为 `pullAll(Entity::getTags, values.toArray())`，避免将整个集合作为一个元素。
- **拦截器**　`Interceptor` 移除已弃用的无集合参数重载，新增 `executeDistinct`、`executeReplace` 和 `executeFindOneAndReplace`。自定义 `Execute` 实现需补齐原子删除、替换和去重查询方法。
- **字段处理**　`AutoFillHandler.handle` 新增 `MongoConverter` 参数。`FieldInformation`、`TypeInformation` 新增实例、所属类及注解查询方法。`HandlerCache.fieldHandlers` 及单参数 `FieldHandler.handler` 已标记弃用。
- **客户端**　`getCollectionManagerMap()` 改为 `getCollectionManagers()`，字符串参数的 setter 改为 `setCollectionManagers(String)`。DBRef 读取、GridFS 创建和 `MongoTransactionalOperate` 改从 `MongoPlusRegistry` 获取客户端，请在首次使用前确认已注册 `MongoPlusClient`。
- **索引**　原 `IndexUtil` 的解析入口改为 `parser.index.Resolver.resolve(Class)`。
- **依赖**　父 POM 将 MongoDB Java Driver 升至 `5.15.0`，Spring Boot 3 和 4 分别升至 `3.5.15` 和 `4.0.7`，同步更新 Spring、AspectJ、Log4j 2 和 Bouncy Castle。
- **构建**　修复源码构建时无法解析本版本 BOM 的问题，补齐 JDK 8 测试工具配置。

---

感谢大家一直以来对 MongoPlus 的支持，也感谢每一位提交问题、反馈使用场景和贡献代码的开发者！

[开发文档](https://mongoplus.com/) · [项目主页](https://gitee.com/aizuda/mongo-plus) · [问题反馈](https://gitee.com/aizuda/mongo-plus/issues)
