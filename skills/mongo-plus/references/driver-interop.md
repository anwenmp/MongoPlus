# 什么时候需要直接调用 Driver

先核对使用的 MongoPlus 版本和注入对象。2.2.0 常见需求可以直接走 [Mapper](crud.md) 或 [Wrapper](query.md)。

| 需求 | 优先入口 |
|---|---|
| 已知实体按 ID 和状态过滤 | `new QueryWrapper<Order>().eq(Order::getId, id).eq(Order::getState, state)` |
| 去重 | `products.distinct(Product::getCategory, query, String.class)` |
| Driver 的 replaceOne 对应操作 | `products.replace(query, next)` |
| 替换并取回文档 | `products.findOneAndReplace(query, next, options)` |
| 同一批写请求含多种操作 | 核对 `bulkWrite` 的 WriteModel 与拦截器路径 |
| 数据库外部写入也要通知 | [Change Streams 示例](events.md) |

确实需要 MongoPlus 未暴露的 Driver 选项时，可通过 `MongoMapper.getCollection()` 取得对应集合。直接访问集合会绕过 Mapper 执行链。租户、逻辑删除、动态集合、版本保护、字段转换和填充都需要单独核对。需要事务时显式选择同一个客户端的 `ClientSession` 重载。

持续监听数据库所有来源的写入、断点重放用 Driver Change Streams。MongoPlus Listener 只能观察当前客户端命令。提前确认部署支持、resume token 的持久化与幂等处理。见[事件](events.md)。

<!-- CAPABILITY_ROWS -->
## 对应盘点项

- **C101 外部持续变更流边界**：`MongoMapper#getCollection`。

源码位置和注册/限制见[能力矩阵](../capabilities.md)；精确重载见[分族签名](api/index.md)；未逐一运行的重载保持UNVERIFIED。
