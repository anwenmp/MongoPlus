# 查询条件与字段映射

## 按 ID 和字段别名查询

知道实体类型就写 `new QueryWrapper<Order>().eq(Order::getId, id)`。只按主键取一条也可以直接调用 `orders.getById(id)`。要增加状态、排序或投影时，把条件交给 `orders.list(query)` 或 `orders.one(query)`。下面的 `orders` 声明为 `MongoMapper<Order>`。

`@ID` 把 `Order::getId` 映射到 `_id`。`@CollectionField("customer_id")` 把 `Order::getCustomer` 映射到 `customer_id`。字段别名只在实体上写一次。可选筛选项用 `eq(condition, getter, value)`，条件为 false 时跳过这一项。

```java
import com.mongoplus.annotation.ID;
import com.mongoplus.annotation.collection.CollectionField;
import com.mongoplus.annotation.collection.CollectionName;
import com.mongoplus.conditions.query.QueryWrapper;
import com.mongoplus.enums.RegexOptions;
import com.mongoplus.mapper.MongoMapper;
import java.util.List;
import java.util.regex.Pattern;
import org.bson.Document;

public class OrderFilters {
    @CollectionName("orders")
    public static class Order {
        @ID public Integer id;
        @CollectionField("customer_id") public String customer;
        public Integer amount;
        public String title;
        public Boolean urgent;
        public List<Shipment> shipments;

        public Integer getId() { return id; }
        public String getCustomer() { return customer; }
        public Integer getAmount() { return amount; }
        public String getTitle() { return title; }
        public Boolean getUrgent() { return urgent; }
        public List<Shipment> getShipments() { return shipments; }
    }

    static QueryWrapper<Order> byId(int id, String customer) {
        return new QueryWrapper<Order>()
            .eq(Order::getId, id)
            .eq(customer != null, Order::getCustomer, customer);
    }

    static List<Document> rows(MongoMapper<Order> orders, int low, int high, String prefix) {
        QueryWrapper<Order> query = new QueryWrapper<Order>()
            .gte(Order::getAmount, low).lt(Order::getAmount, high)
            .or(q -> q.regex(Order::getTitle, "^" + Pattern.quote(prefix), RegexOptions.UNICODE)
                      .eq(Order::getUrgent, true))
            .orderByDesc(Order::getAmount).orderByAsc(Order::getId)
            .projectDisplay(Order::getId, Order::getAmount);
        return orders.list(query, Document.class);
    }

    public static class Shipment {
        public String site;
        public List<Lot> lots;
        public String getSite() { return site; }
        public List<Lot> getLots() { return lots; }
    }

    public static class Lot {
        public String sku;
        public Integer qty;
        public String getSku() { return sku; }
        public Integer getQty() { return qty; }
    }

    static QueryWrapper<Order> byLot(String site, String sku, int minimum) {
        QueryWrapper<Lot> lot = new QueryWrapper<Lot>()
            .eq(Lot::getSku, sku).gte(Lot::getQty, minimum);
        QueryWrapper<Shipment> shipment = new QueryWrapper<Shipment>()
            .eq(Shipment::getSite, site).elemMatch(Shipment::getLots, lot);
        return new QueryWrapper<Order>().elemMatch(Order::getShipments, shipment);
    }
}
```

## 范围、分组和数组

`rows` 要求金额在 `[low, high)` 内，并且标题以指定文本开头或订单标为紧急。`Pattern.quote` 保留用户输入的字面含义。这里显式使用 `RegexOptions.UNICODE`，避免默认的大小写不敏感匹配。验证时可以用大小写仅差一位的记录。

`byLot` 要求同一批发货里的同一条明细同时满足 SKU 和数量。每层 `elemMatch` 传入下一层的 Wrapper。用下列原生条件作对照，再放入反例，一条明细 SKU 正确但数量不足，另一条数量足够但 SKU 不同。两个独立的点路径条件可能命中不同元素。

```javascript
{shipments: {$elemMatch: {site: "A", lots: {$elemMatch: {sku: "X", qty: {$gte: 2}}}}}}
```

`or(q -> q.eq(...).eq(...))` 在该逻辑组中形成不同备选条件。`or` 内的复合分支要检查层次；不要把 Java 链式连续书写当作括号。相同字段范围留在同一组，并核对上下界。普通嵌套对象可用 `FieldChain.of(Order::getAddress).then(Address::getCity).build()` 生成路径，前提是实体有这两个 getter。`buildOption()` 用于需要带 `$` 前缀的聚合字段引用。

`mapper.page(filter, pageNum, pageSize)` 返回 `PageResult<T>`，从第 1 页开始；仅需当前页结果可用 `pageList(filter, pageNum, pageSize, Document.class)`。加唯一的次排序键，避免同值翻页漂移。投影可用 `projectDisplay` 和 `projectNone`；部分文档宜读为 DTO 或 `Document`，不要把残缺实体当作整行回写。每次操作新建 Wrapper，防止排序、投影及条件在请求间累积。

依据 · `QueryWrapper` · `ElemMatch` · `Or` · `Project` · `ConditionUtil` · `MongoMapper` · [官方条件构造器](https://mongoplus.com/docs/conditionBuild.html)
<!-- COMPLETE_COVERAGE -->
## 条件族全景

构造条件用 `new QueryWrapper<Order>()` 或 `Wrappers.lambdaQuery(Order.class)`。已有 `IService<Order>` 或 `IRepository<Order>` 时，可直接 `orders.lambdaQuery().eq(Order::getId, id).one()`。没有独立的 `LambdaQueryWrapper` 类。动态字段应先限定允许的路径，仍用 `eq(path, value)` 等专用条件。只有必须合并外部 BSON 或缺少等价操作才使用 `custom` 或 `Filters`。

| 条件族 | 公开API/操作 | 核对点 |
|---|---|---|
| 比较 | eq/ne/gt/gte/lt/lte/in/nin | boolean condition=false不加入；null、空in、重复列需实际BSON验证 |
| 存在与类型 | exists/type | 缺字段与显式null不是同一场景；TypeEnum按BSON类型 |
| 逻辑 | and/or/nor/not | 同字段多范围与复合分支层级分开检查 |
| 数组 | all/size/elemMatch | elemMatch约束同一元素；嵌套数组逐层进入 |
| 字符串与表达式 | regex/like/mod/expr/jsonSchema/where | 正则选项、字段表达式、服务端禁用脚本等限制独立核对 |
| 位运算 | bitsAllClear/bitsAllSet/bitsAnyClear/bitsAnySet | 位位置、掩码及字段BSON类型按重载 |
| 全文 | text与TextSearchOptions | 传统text索引；Search另见专题 |
| 地理 | near/nearSphere/geoWithin/geoIntersects及box/center/polygon变体 | 对应2d/2dsphere索引、坐标系、单位和排序限制 |
| 投影 | projectDisplay/projectNone及Projection | 包含/排除通常不能随意混用；_id另查 |
| 排序/分页 | orderByAsc/orderByDesc、page/pageList | 明确排序键及页起点；复用会累积状态 |
| 已有外部 BSON | 先检查能否改写为专用条件 | 仅缺少等价入口时合并，核对物理路径与转换 |
| 类型安全嵌套 | FieldChain/FreeFieldChain、SFunction | build/buildOption的字段前缀不同，不把查询路径和表达式引用混用 |

公开方法族及import在[查询API](api/query.md)；地理模型也列入，不因业务使用少而排除。原始BSON不保证所有ConditionHandler元数据都存在。

<!-- CAPABILITY_ROWS -->
## 对应盘点项

- **C019 查询Wrapper与链式终结**：`QueryWrapper`, `Wrappers`, `LambdaQueryChainWrapper`, `ChainWrappers`。
- **C020 比较范围存在与类型**：`Compare`, `DataType`。
- **C021 and-or-nor-not逻辑组合**：`And`, `Or`, `Nor`, `Not`。
- **C022 嵌套字段与类型安全路径**：`FieldChain`, `FreeFieldChain`, `SFunction`。
- **C023 数组all-size-elemMatch**：`All`, `Size`, `ElemMatch`。
- **C024 正则like与大小写**：`Regex`, `Like`, `RegexOptions`。
- **C025 投影排序分页选项**：`Projection`, `Ordered`, `QueryParam`。
- **C026 传统文本查询**：`Text`, `TextSearchOptions`。
- **C027 地理空间查询与模型**：`GeoSpatial`, `GeoNear`, `Coordinate`, `GeoBox`, `GeoCenter`。
- **C028 位运算与expr-jsonSchema-where**：`Bitwise`, `Expr`, `JsonSchema`, `Where`, `Mod`。
- **C029 仅在缺少等价条件时组合已有 BSON**：`Wrapper`, `Filters`。
- **C109 字段别名与实体条件映射**：`SFunction#getFieldNameLine`, `CollectionField`, `Eq#eq`。

源码位置和注册/限制见[能力矩阵](../capabilities.md)；精确重载见[分族签名](api/index.md)；未逐一运行的重载保持UNVERIFIED。
