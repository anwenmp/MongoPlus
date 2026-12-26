# MongoPlus 2.2.0 公开声明

按根 POM 的模块及独立索引工具提取。共 653 个 Java 文件，623 个公开类型声明，44 处公开注解声明，43 个不同注解全名。Boot 和 Solon 分别声明了同名的 `@Mongo`。统计不含本地测试工程。

| 模块 | 生产源码 | 公开声明 |
|---|---|---|
| mongo-plus-annotation | 84 | 83 |
| mongo-plus-bom | 0 | 0 |
| mongo-plus-boot | 20 | 20 |
| mongo-plus-boot-starter | 7 | 7 |
| mongo-plus-boot4-starter | 6 | 6 |
| mongo-plus-core | 487 | 472 |
| mongo-plus-indexer | 20 | 9 |
| mongo-plus-sensitive-word | 10 | 9 |
| mongo-plus-sharding | 7 | 7 |
| mongo-plus-sharding-boot-starter | 2 | 1 |
| mongo-plus-solon-plugin | 10 | 9 |

[能力目录](../capabilities.md)有 110 项，含容器和 Driver 边界。[注解目录](../annotations/index.md)列出各声明的属性和默认值。[公开类型](public-types.md)按模块区分同名类。

这里统计源码声明。示例编译、实发命令和结果对照的范围见[验证说明](../references/verification.md)。本地重建时，文件 SHA-256 和原始声明保存在 `audit/source-inventory.json`。
