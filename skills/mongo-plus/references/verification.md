# 如何核对示例和 API 行为

## 哪些结果可以引用

[公开声明](../audit/coverage-report.md)记录生成索引时根 POM 的版本。签名索引只记录声明，示例编译只说明在指定类路径中可以编译。只有收到实际命令、原生对照与完整结果都符合预期，才把该重载标为 `LIVE_PASS`。未执行记 `NOT_RUN`，仍有歧义的行为记 `CONTRACT_UNRESOLVED`。

下面是本地临时实例的 2.2.0 对照范围。本次覆盖 24 个数据库用例，使用 JDK 17、Driver 5.15.0、MongoDB 7.0.24。使用真实业务代码块，Driver 通过 `CommandListener` 记录两侧的 `CommandStartedEvent`。完整测试数据、原生命令和断言见[验证程序](../scripts/LiveValidation.java)。

| 示例 | 核对的命令 | 观察到的结果 |
|---|---|---|
| [ID、别名、可选条件](query.md) | find 的 filter 使用 `_id` 和 `customer_id`，跳过可选条件时只剩 `_id` | A 与未指定客户各命中一条，B 无结果 |
| [范围、分组、嵌套数组](query.md) | find 的 filter、sort、projection 和两层 $elemMatch | 金额顺序 19、15。只有第 1 条订单的同一明细满足两个条件 |
| [抢单、版本、删草稿、移除元素](update.md) | update 的 q、u 和 delete 的 deletes | 重复抢单与旧版本更新第二次均为 false。删除一条草稿，仅移除满足条件的元素 |
| [实体自动填充](mapping.md) | insert 和 update 的时间字段、枚举值及 Java 对象回写 | 插入时两个时间相同，更新只填 updated_at，保留原创建时间 |
| [去重](crud.md) | distinct 的 key 为 category_name，query 限定 active | Mapper 与绑定链都得到 A、B |
| [整条替换](crud.md) | update 的 u 不含 _id，findAndModify 比较 query、update 和 new 选项 | 旧字段移除、原 ID 保留。未匹配时修改数为 0，返回文档的重载得到 null。分别核对 BEFORE、AFTER 与绑定链 |
| [按客户分组](aggregation.md) | 完整 $match、$group 管道 | A 合计 15，B 合计 7 |
| [每单最高报价](aggregation.md) | 完整 $lookup、let、子管道与外层排序 | 并列取 ID 较小的有效报价，无匹配的订单保留空数组 |

写操作从相同初始数据分别执行，比较两边的返回值和全量最终文档。分组结果按分组键排序后比较。该数据库夹具没有启动 Boot、Solon、事务副本集、Search 服务或自定义拦截器。不能将普通集合的结果外推到这些场景。

## 在源码仓库重建

仅版本号变化时无需重建。公开 API 或配置变化时刷新索引，行为变化时复核相关示例和说明。历史验证结果保留实际测试版本。

日常使用只需 Markdown。维护者在仓库的 `skills/mongo-plus` 目录执行下列命令，使用 Python 3.10 或更高版本，设置 JAVA_HOME 指向 JDK 17。本地 Maven 库需备齐 `compile_sources.py` 中列出的依赖。替换示例中的三个占位路径。

```text
python scripts/refresh.py
python scripts/compile_sources.py --jdk <JDK目录> --repository <Maven本地库>
python scripts/validate_skill.py --jdk <JDK目录>
python scripts/run_live.py --jdk <JDK目录> --mongod <mongod可执行文件>
python scripts/finalize_report.py
```

- `refresh.py` 重新解析根 POM 中的生产模块，更新注解、能力表、API 签名、配置字段表、专题末尾的索引及相对链接。业务示例直接维护在专题中。注解用法在 `build_annotations.py`，能力和 API 对应关系在 `build_inventory.py`。
- `compile_sources.py` 只在本目录的 `validation/` 下编译，`latest-build.txt` 指向本次构建目录。其中 `runtime-classpath.txt` 只用于 Core 数据库对照，`boot3-classpath.txt` 和 `boot4-classpath.txt` 分别用于 Spring Boot 3、4。`validate_skill.py` 比对源码哈希、公开类型、注解默认值、能力与来源，使用独立包名在两套 Starter 类路径下分别编译 Markdown 中的 Java 代码块。再用 `javap` 检查示例实际绑定的字段重载，包括回调中的查询条件。动态路径与外部 BSON 在专题里单独说明，避免混入常规实体示例。
- `run_live.py` 仅启动新的本机临时 mongod，结束后关闭该进程并删除临时数据目录。每轮的 `commands.jsonl` 包含 MongoPlus 命令、原生对照、结果和写入后状态。无需传入应用 URI 或账号。原始索引 JSON 和编译产物不随 Skill 分发。
- 单独检查站内链接用 `python scripts/check_links.py`。已有 skill-creator 和 PyYAML 时可用 `python scripts/run_creator_validation.py --validator <quick_validate.py路径>` 检查入口格式。
- 测试助手选型时，提供业务问题、实体和变量的真实声明类型，先让独立评估者只依靠 Skill 作答。用 `python scripts/compile_blind.py --jdk <JDK目录> --source <答案.java>` 在两个版本下编译答案，逐项核对方法选择、字段映射、原生命令和完整结果。

新重载要分别记录 import、完整签名、参数、注册条件、异常边界和结果。事务另用独立客户端检查可见性，聚合核对全部子管道。出现差异先保留证据，避免按单个用例更改 API 契约。
