# 接入、保存与读取

“在已有订单服务加一个按 ID 获取订单的方法”“能否在现有 Mapper 上直接开更新链？” 先看注入变量的**声明类型**。本页以本次盘点的 2.2.0 源码为基线，范围见[源码盘点](../audit/coverage-report.md)。

| 项目已有入口 | 可直接调用 |
|---|---|
| `MongoMapper<T>` | 实体绑定的 `save(T)`、`getById(Serializable)`、`list(Wrapper<T>)`、`updateById(T)`、`removeById(Serializable)`、`page(...)`；扩展此接口的应用 Mapper 可由 Spring `@MongoMapperScan` 扫描 |
| `IRepository<T> extends MongoMapper<T>` | 另有 `lambdaQuery()`、`lambdaUpdate()`、`lambdaAggregate()` 和绑定实体的常规索引操作；实现为 `RepositoryImpl<T>` |
| `IService<T> extends IRepository<T>` | 保留上两层能力；`ServiceImpl<T>` 继承 `RepositoryImpl<T>`。项目可把业务子类注册为 Bean |
| `BaseMapper` | 非泛型接口；有显式实体、结果类型或数据库/集合重载。已有 typed Mapper 可用 `getBaseMapper()` 与 `getGenericityClass()` 进入对应重载 |

```java
import com.mongoplus.annotation.ID;
import com.mongoplus.annotation.mapper.Mongo;
import com.mongoplus.annotation.collection.CollectionName;
import com.mongoplus.mapper.MongoMapper;

@CollectionName("orders")
public class OrderRecord {
    @ID private String id;
    public String getId() { return id; }
    public void setId(String id) { this.id = id; }
}

@Mongo
interface OrderMapper extends MongoMapper<OrderRecord> {}

class OrderReader {
    private final OrderMapper orders;
    OrderReader(OrderMapper orders) { this.orders = orders; }
    OrderRecord byId(String id) { return orders.getById(id); }
}
```

在应用的扫描包中注册该 Mapper，按需将 `OrderReader` 注册为 Bean。当前Boot 3 的入口为 `mongo-plus-boot-starter`，Boot 4 为 `mongo-plus-boot4-starter`，Solon 为 `mongo-plus-solon-plugin`。连接配置位于 `mongo-plus.data.mongodb`。先沿用项目的 BOM、扫描范围和 ID 类型；字符串业务键与 BSON ObjectId 应按实际持久化类型匹配。

批量同类实体走 `saveBatch(Collection<T>)`，先处理空集合。`one(wrapper)` 可能返回 null；有唯一性要求时还要建立唯一索引。`saveOrUpdate(entity)` 根据 ID 选择路径，传入已有业务 ID 不能保证“库中不存在就插入”；有并发唯一约束的业务先定义唯一键、冲突和重试语义。`getCollection()` 返回 Driver 集合，直接读写会跳过 Mapper 的实体转换与执行拦截。

依据 · `MongoMapper` · `IRepository` · `IService` · `MongoMapperImpl` · `BaseMapper` · `MongoMapperScan` · [官方快速上手](https://mongoplus.com/docs/started.html)
<!-- COMPLETE_COVERAGE -->
## 完整访问能力

| 需求 | 优先入口 | 语义边界 |
|---|---|---|
| save单条/批量 | MongoMapper.save/saveBatch | InsertOneOptions为正常单条入口；单条save(T,InsertManyOptions)已弃用；空批次先处理 |
| 存在则更新 | saveOrUpdate、saveOrUpdateWrapper、saveOrUpdateBatch系列 | boolean isQueryDatabase重载与默认版本分别核对；不是唯一键原子upsert保证 |
| 实体修改 | updateById/updateByColumn/updateBatchByIds | entity转换、fill与版本插件路径；不是整文档替换 |
| 条件更新 | BaseMapper.updateOne/update，绑定lambdaUpdate | 单条/多条、Options、modifiedCount布尔包装要区分 |
| 删除 | removeOne/remove、按ID/列/batch | 逻辑删除拦截器可能改为update；物理删除不靠方法名猜测 |
| 读取 | one/list/getById/getByIds/getByColumn/exist | one无值为null；不是多值唯一性验证 |
| 分页与计数 | page/pageList/count/recentPageCount | page含总数，pageList仅列表；空条件可能走估算计数；分页稳定排序 |
| 原子删除并返回旧值 | findOneAndRemove | Options、投影与排序选中的记录按重载核对，不能按普通remove布尔结果处理 |
| 原始Document | BaseMapper显式database/collection重载 | 无实体namespace；必要时UnClassCollection标记元数据，隔离规则需显式配置 |
| 原生命令 | SuperMapper.command、queryCommand | queryCommand的结果类型及返回形状按签名；DDL命令不等于普通CRUD |
| 批量WriteModel | bulkWrite | Driver Insert/Update/Delete/Replace model不同；实体转换与拦截器模型回写不能默认等价 |
| 按字段去重 | `distinct(getter, query, String.class)` | 返回字段值列表，结果类型是单个值的类型 |
| 替换整条文档 | `replace(query, entity)` | 返回 Long 类型的实际修改数 |
| 替换并返回文档 | `findOneAndReplace(query, entity, options)` | 通过 ReturnDocument 选择替换前或替换后的值 |

所有实体Mapper、Repository和Service最终委托非泛型BaseMapper；MongoMapper不继承BaseMapper。Document/Map/DTO结果与实体集合类型分开选择，嵌套泛型用TypeReference，不能以Class<List>保留元素类型。精确重载在[访问API](api/data-access.md)，原始BSON会绕过哪些转换见[映射](mapping.md)。

## 去重与替换

“列出在售商品的所有分类”用 `distinct`。只改价格时用 `set`。要用一份完整商品资料覆盖原文档才选 `replace` 或 `findOneAndReplace`。

```java
import com.mongodb.client.model.FindOneAndReplaceOptions;
import com.mongodb.client.model.ReturnDocument;
import com.mongoplus.annotation.ID;
import com.mongoplus.annotation.collection.CollectionField;
import com.mongoplus.annotation.collection.CollectionName;
import com.mongoplus.conditions.query.QueryWrapper;
import com.mongoplus.mapper.MongoMapper;
import com.mongoplus.repository.IRepository;
import java.util.List;

@CollectionName("products")
public class Product {
    @ID public Integer id;
    @CollectionField("category_name") public String category;
    public Boolean active;
    public Integer getId() { return id; }
    public String getCategory() { return category; }
    public Boolean getActive() { return active; }

    static List<String> categories(MongoMapper<Product> products) {
        QueryWrapper<Product> query = new QueryWrapper<Product>().eq(Product::getActive, true);
        return products.distinct(Product::getCategory, query, String.class);
    }

    static List<String> categoriesOnChain(IRepository<Product> products) {
        return products.lambdaQuery().eq(Product::getActive, true)
            .distinct(Product::getCategory, String.class);
    }

    static Long replace(MongoMapper<Product> products, int id, Product next) {
        return products.replace(new QueryWrapper<Product>().eq(Product::getId, id), next);
    }

    static Product replaceAndRead(MongoMapper<Product> products, int id, Product next) {
        return products.findOneAndReplace(new QueryWrapper<Product>().eq(Product::getId, id),
            next, new FindOneAndReplaceOptions().returnDocument(ReturnDocument.AFTER));
    }
}
```

- `distinct` 读取 `category_name` 的不同值，过滤器只取在售记录。要统计每个分类的数量或金额，使用[分组聚合](aggregation.md)。需要嵌套泛型时查 `TypeReference<R>` 重载。
- `replace` 按条件替换一条记录。框架将实体转换为替换文档并移除其中的 `_id`。匹配的原记录保留主键，替换文档中省略的普通字段会消失。应用判断匹配情况时不能只看修改数。在 MongoDB 7.0.24 的对照用例中，连续提交相同的替换内容，两次都返回 1，原生 `replaceOne` 的修改数也相同。
- `findOneAndReplace(query, next)` 默认取旧值。上例传入 `AFTER` 取新值，未匹配且未启用 upsert 时返回 null。显式传 options 时把投影和排序也设在 options 上。已有绑定查询链也可调用 `products.lambdaQuery().eq(Product::getId, id).findOneAndReplace(next)`。
- `replaceOne` 是 Driver 中的方法名。MongoPlus 的对应入口叫 `replace`。不要把返回的修改数作为匹配数或新插入记录的 ID。

<!-- CAPABILITY_ROWS -->
## 对应盘点项

- **C006 实体Mapper访问层**：`MongoMapper`, `MongoMapperImpl`。
- **C007 无绑定实体BaseMapper**：`BaseMapper`, `Mapper`, `SuperMapper`。
- **C008 Repository与Service**：`IRepository`, `RepositoryImpl`, `IService`, `ServiceImpl`。
- **C009 单条保存与ID回写**：`MongoMapper#save`。
- **C010 批量保存与saveOrUpdate**：`MongoMapper#saveBatch`, `MongoMapper#saveOrUpdate`。
- **C011 实体更新与按ID批改**：`MongoMapper#updateById`, `MongoMapper#updateBatchByIds`。
- **C012 单条与批量删除**：`BaseMapper#remove`, `BaseMapper#removeOne`。
- **C013 单条读取与存在性**：`MongoMapper#one`, `MongoMapper#exist`。
- **C014 分页与计数**：`PageParam`, `PageResult`, `BaseMapper#page`, `BaseMapper#recentPageCount`。
- **C015 批量WriteModel操作**：`BaseMapper#bulkWrite`。
- **C016 原生Document与BSON命令**：`SuperMapper#command`, `BaseMapper#queryCommand`。
- **C017 按字段去重 distinct**：`MongoMapper#distinct`, `ChainQuery#distinct`。
- **C018 findOneAndRemove与返回删除前文档**：`BaseMapper#findOneAndRemove`。
- **C102 整条替换与修改数 replace**：`MongoMapper#replace`, `BaseMapper#replace`。
- **C103 替换并返回旧值或新值 findOneAndReplace**：`MongoMapper#findOneAndReplace`, `ChainQuery#findOneAndReplace`。

源码位置和注册/限制见[能力矩阵](../capabilities.md)；精确重载见[分族签名](api/index.md)；未逐一运行的重载保持UNVERIFIED。
