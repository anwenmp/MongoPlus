# MongoPlus 发布前真实数据库回归

## 在仓库根目录执行

使用 JDK 17 和 Maven。当前测试工程使用 Spring Boot 3.4.2、Spring Boot 4.0.1 和 Solon 3.0.1。测试代码、构建辅助脚本和汇总器都在 mongo-plus-test 下，三个原有测试工程提供各自的容器、依赖与 Failsafe 生命周期。

```powershell
mvn -f mongo-plus-test/release/pom.xml -T 3 -fae "-Dmaven.javadoc.skip=true" "-Dfailsafe.failIfNoSpecifiedTests=false" clean verify
```

- 从同一工作区的源码构建发布模块。请等这次 Maven 结束后再运行其他会改写相同 target/classes 的构建，避免加载到编译中的类。
- 数据库参数源为 `mongo-plus-test/src/main/resources/application.yml`。boot3、boot4、solon 三个测试工程的 application.yml 须与该文件逐字节一致。启动前校验打包后的资源，启动后核对绑定的主机、数据库和 SRV 设置。数据库配置不随交付包分发。
- `-T 3` 允许三个容器并行。单个容器按类串行，每个类使用新 JVM。每个运行环境连接和用例中新建的独立客户端先通过只读 ping 探测可用性。服务器选择超时或无法打开连接时，ping 最多尝试五次。断言失败和写操作不会被自动重跑。
- Solon 工程保留历史离线测试执行段，本工作区未提供对应测试类。命令允许该段无匹配项。真实测试段会按共享源码目录的 `*LiveIT.java` 检查每个环境是否实际执行了全部套件，同时检查非空记录、命令及返回数量、Failsafe 计数、签名归属和清理记录。只运行 Surefire 的 test 阶段不会启动这组真实回归。
- 为定位失败可在上述命令中加 `"-Dit.test=QueryLiveIT"`。筛选执行的报告带有 Filtered run 标识。发布前应再次执行完整命令。

## 乐观锁、逻辑删除、ID 和包扫描专项复测

仅执行本次四个专项类，保留原有七个相关测试类一起验证。

```powershell
mvn -f mongo-plus-test/release/pom.xml -T 3 -fae "-Dmaven.javadoc.skip=true" "-Dfailsafe.failIfNoSpecifiedTests=false" "-Dit.test=IdCriticalLiveIT,LockCriticalLiveIT,LogicCriticalLiveIT,ScannerCriticalLiveIT,FeatureLiveIT,ContainerExtraRetryLiveIT,MappingExtraProxyLiveIT,PolicyLiveIT,IdentifierLiveIT,StorageLiveIT,AnnotationScannerLiveIT" clean verify
```

这条命令的报告标为筛选执行。全量发布命令仍会自动包含这四个新增类。筛选报告中，未被选中的接口不会继承历史通过状态。

| 专项类 | 实际场景及判定 |
| --- | --- |
| LockCriticalLiveIT | 每轮 8 个实体副本同时竞争一条带版本的记录，核对每条实发过滤器、版本递增、修改数和胜方数据。覆盖单条、批量、bulk、替换及查找并替换的重试末次命中、失败和回调 |
| LogicCriticalLiveIT | 每种删除方式独立验证 11 个场景。检查已删除记录、重复请求、空匹配、排序规则、索引提示、独立和组合 comment 与 let 等选项。原生 updateOne 或 updateMany 对照全表，确认记录总数不变 |
| IdCriticalLiveIT | 检查 32×32 个节点编号组合、8 个越界输入、共享序列 8 线程共 8192 个 ID、两个边界节点自动生成及自增计数器。核验唯一性、节点位、时间、实发主键及原生回读 |
| ScannerCriticalLiveIT | 运行时编译实体，使用独立类加载器检查普通目录、带中文空格及加号的目录和 JAR、双 JAR、混合根。对扫描到的每个实体实际执行保存及查询，对比原生结果 |

ConcurrentLive 仅由并发专项使用。按 Driver 的连接 ID 和请求 ID 配对命令与回复，避免多线程返回顺序不同导致错配。并发测试在单个测试 JVM 内运行。共享生成器使用真实时钟，不强制时钟回拨。扫描用的目录和 JAR 在 finally 中删除。

本次复测修复了两个目录扫描问题和一处逻辑删除选项问题。目录文件路径从 URI 解码，递归加载沿用线程上下文加载器。逻辑删除独立传递 comment 和 let，仅设置 comment 时也需要在命令上保留它。

## 如何查看结果

`mongo-plus-test/target/reports/latest.txt` 是最近写入的批次目录名。运行期间报告会逐个容器更新。发布前应确认 Maven 构建成功、README.md 同时含三个环境、各自有 .verified 文件且清理数相符。构建在测试开始前失败时，latest.txt 可能仍指向上一批。每个批次单独保留。

| 文件 | 用途 |
| --- | --- |
| index.html | 离线筛选模块、方法、参数、状态和重点接口，展开签名查看用例名 |
| README.md | 分环境执行结果、清理、模块覆盖、选定接口族覆盖和异常原因 |
| baseline-2417.tsv | 固定原清单的 2,417 个签名，逐一列出用例、结论和排除或未执行原因 |
| business-api.tsv | 指定六模块的完整签名清单去掉已审核的免测项，保留 NOT_RUN |
| business-uncovered.tsv | 六模块扣除免测项后的缺口，包括失败、未执行和未覆盖 |
| excluded.tsv | 原先没有用例且经核对无业务逻辑的声明与理由。每条绑定模块和完整方法签名 |
| inventory.tsv | 七个模块编译产物中的公开方法声明，逐重载一行 |
| api.tsv | 每个签名与通过用例的对应关系、状态 |
| focus.tsv | 查询、更新、Mapper/Repository、索引、聚合、构造工具的指定声明集合。选择规则见 LiveReport.family |
| uncovered.tsv | 所有尚无有效覆盖的签名。按 module 筛选可排除额外统计的 mongo-plus-boot |
| cases.tsv | 环境、用例、API、状态、原因。同一用例可验证多个方法，不应按此表行数统计测试数 |
| boot3.jsonl、boot4.jsonl、solon.jsonl | 每条为一个 JUnit 用例，包含 test、api、signatures、status、reason、commands、results 和 blocked。按 test 串联明细和断言源码 |
| cleanup.tsv | 按环境记录集合创建和删除后的复查。CLEANUP_FAILED 或缺少 CLEAN 需核对本轮精确集合名 |
| 各工程 target/release-live/批次/failsafe-reports | JUnit XML、异常堆栈和 Maven 汇总 |

签名按声明类、方法名和擦除后的参数类型区分。接口与实现分别统计，跨环境重复运行不重复计算。扫描包括公开注解属性、枚举、访问器、扩展点等，排除构造器、非公开类型、合成方法。调用反射目标或显式验证的方法才建立映射。一次通过且没有失败记录才算覆盖。未编写测试的签名列入 UNCOVERED。环境能力不足的已编写用例列入 NOT_RUN。通过数量包括预期拒绝且已验证错误和数据库状态的边界用例。签名覆盖不代表所有输入、组合和行为分支均已验证。

### 覆盖口径

- `coverage/baseline.tsv` 固定了上次六模块的 2,417 个未覆盖声明。其余 TSV 逐条列出免测原因。完整清单另外纳入共享的 mongo-plus-boot，避免把共享实现漏记或计入六模块分母。
- 只对原缺口中经过审查而无需另写用例的声明使用 EXCLUDED，包括纯读写字段、标准对象方法、自动生成的枚举方法、无动作的默认实现和固定返回值。已经在真实场景用到并验证的访问器仍保留其用例证据。带有解析、缓存、映射、验证、全局配置变更或其他逻辑的方法不因命名被排除。
- NOT_RUN 不进入通过数，也不从功能签名分母扣除。例如两个 geoHaystack 重载在三个环境各跳过一次，按用例计六项，按 API 计两项。任一环境有断言失败的签名优先记 FAILED。在项目升级后原声明消失时，基准表显示 REMOVED。增加的新方法由当次编译清单自动收录。
- 在 cases.tsv 找到 profile 和 test 后，按 test 在对应环境的 JSONL 查看命令和结果。断言、参数、边界用例与原生命令写在同名的测试类及其辅助类中。多个参数或注解共同影响一条命令时会共用用例。覆盖关系由测试显式记录或在反射调用时记录，不能作为所有分支的执行证明。
- dropCollection 的两个重载各自显式创建和删除一个专用集合，复查为空后记录释放时的命令数量，命令校验仅认可释放前的操作。清理器不会再次删除已经释放的名称。
- 客户端拒绝的全表写入保存在 blocked。该字段保留实际拦截的命令、异常类型和 Driver 提供的失败事件。未收到响应时不生成响应。commands 和 results 顺序配对，强制要求至少一条针对本轮集合的操作得到服务器确认。
- 每批局部排查和完整验证均使用独立目录。不要将探针、其他批次、纯编译或 JUnit 以外的检查并入本批通过数。

## 场景和证据

- QueryLiveIT、SpatialLiveIT、StateLiveIT、BsonLiveIT 检查条件、逻辑嵌套、文本与地理查询、投影、排序和复用。当前源码的 Lambda 查询使用 QueryWrapper 的 Getter 重载、lambdaQuery() 和链式类型。没有名为 LambdaQueryWrapper 的独立公开类。
- CrudLiveIT、ReadLiveIT、UpdateLiveIT、ChainLiveIT、IndexLiveIT 验证 Mapper、Repository、分页、distinct、写入结果和实际索引。写入对照组在同批专用集合执行原生操作并比较最终文档。
- AggregateLiveIT、AccumulatorLiveIT、ExpressionLiveIT、PipelineLiveIT、OptionsLiveIT 验证实际 pipeline、表达式、累加器、选项、输出和变更流。使用 Driver CommandStartedEvent 捕获命令，通过 MongoPlus 的监听器接收。记录移除部分会话与集群元数据，保留命令体和结果摘要。异常详情以 Failsafe 为准。
- FeatureLiveIT、RuntimeLiveIT 检查容器装配、字段别名、自动填充、BSON 日期与 Instant、版本冲突、逻辑删除、租户、动态集合、拦截顺序、监听器、敏感词。多数据源使用相同 YAML 部署和数据库上的两个独立客户端，检查 ClusterId 切换、恢复与跨客户端回读。未验证跨物理集群故障转移。
- StorageLiveIT 验证 UUID、ULID、雪花 ID、自增 ID、GridFS 文件名、元数据、分块及完整下载内容。ObjectId 在 FeatureLiveIT 验证。GridFS 用例显式向 MongoPlusRegistry 注册容器的真实客户端，没有对默认 bucket 写入，也没有验证该注册是否能自动完成。
- CapabilityLiveIT 先探测 hello、真实 session 及事务读，再分别验证事务各入口的提交和回滚。Search 与 Vector 先列索引并检查创建能力，使用 MongoPlus 注解建索引，等待 READY 和 queryable 后执行搜索，对比原生结果。已识别的拓扑、权限和能力限制记录 NOT_RUN。未知异常、建索引失败、150 秒内未就绪或数据不符按失败处理。

- Annotation 系列验证索引注解、时序集合、JAR 扫描、字段元数据、投影、地理类型、搜索和向量定义。同义词注解在本地 JDK 用本轮字典集合名编译，核验实际查询结果。geoHaystack 在 hello 返回的 maxWireVersion 达到 13 时跳过，防止把构造 BSON 当作 server 支持的证据。
- MappingExtra 系列验证类型处理器、对象和文档转换、编码器、缓存、加解密、GeoJSON、代理和过滤器。逻辑删除覆盖单条和多条的有选项与无选项四种组合，使用相同初始数据执行 Driver 对照。
- ContainerExtra 系列覆盖运行时配置、重复创建客户端、敏感词、动态集合路由、变更记录和重试。三种写入验证最后一次重试成功时的实际写入、原生文档和回调序列。测试观测到 processIntercept=true 时选用原始执行器，异步重试等待 Future 完成。注释与实现可能存在差异，未改动这两项行为。
- ExecutorLiveIT、PolicyLiveIT、EventLiveIT、AuditLogLiveIT 验证带会话和普通执行器、手动事务、拦截器、命令事件及各日志适配器。工具方法使用真库读取的输入或将其输出用于真实读写，并核对本轮数据。日志适配器对照实际命令事件和回读数据。
- FieldsLiveIT、IdentifierLiveIT、ValidationLiveIT、TextToolsLiveIT 检查字段操作、标识符、比较器、文本与校验。BackupLiveIT 只备份显式指定的本轮临时集合，导入前逐批检查数据库、数据源、集合和记录。导入只重建该集合，最后核对完整数据，删除临时压缩包。
- GridFS 默认工厂验证 bucket 名为 fs，随后将同一管理器切换到显式创建的本轮 bucket，再验证上传、分块和下载。没有读写默认 fs.files 或 fs.chunks。

### 查询示例

```java
var query = new QueryWrapper<Row>().eq(Row::getScore, 2);
var result = mapper.list(query, Document.class);
var expected = raw.find(Document.parse("{score:{$eq:2}}")).into(new ArrayList<>());
assertEquals(expected, result);
```

同一组四条记录的 score 为 1 至 4。字符串字段名与 Getter 分别调用。eq 为真时选择 r2，带条件开关的重载传 false 时不追加该条件。in 和 nin 分别验证集合和可变参数。完整参数组合可从 QueryLiveIT.run 和各环境 JSONL 对照查看。

普通 Getter 形式的 mergeObjects 保留裸字段名。在需要文档值的上下文中，测试要求服务端和原生命令以相同错误码拒绝，再回读数据。需要字段引用时使用 mergeObjectsOption。只传 CollationStrength 的重载采用 en 区域规则，本次用 SECONDARY 对照大小写匹配。其他语言排序需要单独验证。

## 隔离和清理

每个环境独立生成 `mp_it_<32位随机串>_`，再按套件、场景和对照组区分集合。显式 createCollection 成功后才登记所有权。自增计数器指向本轮独立集合。GridFS 两组 files、chunks 集合也逐个登记。聚合输出只指向本轮创建的目标。索引操作限定于本次新建集合，无数据库级配置变更或整库删除。

JUnit AfterAll 逐一清理登记集合并用精确名称复查，清理错误记录在 resources.tsv 并使验证失败。强制结束进程或断网可能阻止清理，这时查看对应工程 `target/release-live/批次/live-report/运行标识/resources.tsv`，按已确认创建的完整集合名核查。不要按前缀批量删除。诊断日志和命令记录可能包含本地环境信息，仅保存在本地。

## 本轮复现和修复

| 回归用例 | 修复前的真实现象 | 修复及验证 |
| --- | --- | --- |
| FeatureLiveIT.tenant | 开启租户隔离后无条件 count() 将 Document 强转为 BasicDBObject，抛出 ClassCastException | 空过滤器初始化为 BasicDBObject。两个租户各一条数据，A 的无条件与带条件计数均为 1，B 的数据未被更新 |
| FeatureLiveIT.mapping | 原始文档包含 BSON 日期，实体读回的 Instant 却为 null | 对 Date 按毫秒转换，断言精确还原 2025-01-02T03:04:05.123Z |
| OptionsLiveIT 中的 collation | 指定比较强度时遗漏区域，服务端返回 40414 | 使用 en 补齐区域。原生查询和框架查询都应返回两份 blue 文档，查询字面值为 BLUE |
| StorageLiveIT.Sequence | Solon 未配置自定义生成器时将默认生成器替换为 null，ASSIGN_ID 保存失败 | 仅在取得非空生成器时覆盖默认实现。连续两次保存应生成不同的正 Long，原始文档的 _id 必须和实体一致 |
| StorageLiveIT 中的两个路径上传重载 | GridFS 的 filename 持久化了本地路径，调用方指定的 sample.bin 丢失 | 将 filename 传给流上传方法。用独立的 Driver bucket 比较文件名、长度、块尺寸和元数据，再从实际 bucket 下载比对二进制内容 |

| BsonLiveIT | IterableOperatorFilter 的 BasicDBObject 分支将 nin、all 都写成 in | 保留 operatorName，用原生过滤条件对照结果集 |
| BsonLiveIT | 自定义过滤器 JSON 往返将较小的 BSON Int64 变成 Int32，类型表达式少返回四行 | 改用扩展 JSON，检查命令类型和原生结果 |
| MappingExtraProxyLiveIT | 单条逻辑删除会改动两行，传 DeleteOptions 时还触发 ClassCastException | 分别调用单条与多条更新，将删除选项转换为兼容的更新选项 |
| ContainerExtraRetryLiveIT | 最后一轮已经修改一条记录，仍执行 fallback | 检查所有受支持写入类型的最终结果，核验 UPDATE、UPDATE_ONE、BULK_WRITE |
| ContainerExtraConnectionLiveIT | 多次构建 URI 修改原始配置并重复编码 | 只在局部变量编码并重建 URI，重复连接相同真实数据库 |
| AnnotationBuilderLiveIT | 旧版 Projection 的 display、none 构造结果为空 | 直接给构建器写入列名及 1 或 0，核对字符串与 Getter 重载 |
| AnnotationScannerLiveIT | Failsafe 以 JAR 加载实体时无法扫描 | 使用独立 JarURLConnection 读取归档并验证实际实体查询 |
| Annotation 与 MappingExtra 系列 | 实体变更后读取旧值、集合泛型未解析、无参 getter 查找失败、字段类型被当成 Class | 直接读取字段，修复泛型初值判断、无参查找和类型解析 |
| MappingExtra 系列 | MultiLineString 重复遍历最外层坐标，SearchParseTemp 解析动态索引为空或未写入模型 | 逐条折线转换，复用 SearchParse 的索引构建逻辑 |
| IdentifierLiveIT | 有效雪花节点编号被拒绝 | 校验两个编号的 0 至 31 闭区间和越界值 |
| AuditLogLiveIT | 三个日志重载没有实际输出 | 修复 Log4j2LoggerImpl.debug 和 JakartaCommonsLoggingImpl.error 两个重载，按真实命令内容校验日志 |

## 适用范围

- 本次发布组合的 JDK 为 17，Boot 3/4 使用 MongoDB Java Driver 5.13.0，Solon 使用 5.15.0。项目当前默认 Driver 为 5.15.0。逻辑删除补丁在运行时兼容不提供 comment、let 的早期 Driver，但使用 4.4.2 直接重新编译该变更不在此次验证范围内。
- Search 选项的命令断言证明参数传递及索引状态，不能据此推断每一个后端版本都会执行所有细节，例如 ignoreAbove 的长度截断。Jakarta Commons 日志用例验证消息和异常输出，没有把该适配器视作支持 SLF4J 占位符的格式化器。
- OneExecutorStrategy 系列的 method() 在单条保存、更新、删除时返回相应的普通操作枚举。代理缓存仍按单条操作键路由，并已在独立文档上验证实际单条效果。枚举是否应改为单条操作仍待确定，标记为 CONTRACT_UNRESOLVED，不改变现有 API。

## 本地交付

测试工程在当前工作区被 .git/info/exclude 排除。源码包保留相对路径、原有运行工程 POM、共享测试代码和本说明，另附 production-extended.patch（相对当前 HEAD 的累计改动）和 production-increment.patch（相对前一轮六个文件的增量）。这两个补丁按工作区状态选择其一。当前工作区已经应用修复。在其他同版本检出目录使用前先检查补丁是否适用，并在本地单独配备各工程的 YAML。
