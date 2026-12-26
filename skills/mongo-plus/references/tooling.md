# 维护源码索引

`mongo-plus-indexer` 有独立的 Java 17 POM。根 POM 和 BOM 均未将它作为框架模块引入。CLI 为 `MongoPlusIndexerMain` 与 `MongoPlusPipelineIndexerMain`，应用无需引入这个工具。

本 Skill 使用 JDK 的源码解析器获取[类型和模块范围](../audit/coverage-report.md)，不依赖本地 `tools/`、旧 JSONL 或某个 IDE。重建步骤见[验证说明](verification.md)。

<!-- CAPABILITY_ROWS -->
## 对应盘点项

- **C100 源码索引开发工具**：`MongoPlusIndexerMain`, `MongoPlusIndexer`。

源码位置和注册/限制见[能力矩阵](../capabilities.md)；精确重载见[分族签名](api/index.md)；未逐一运行的重载保持UNVERIFIED。
