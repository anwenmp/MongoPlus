# 原子写、版本冲突与批量修改

“只有待处理的订单才允许抢单”“两人打开同一单据，旧页面保存时应提示冲突。” 先确定要比较的旧值。抢单比较原状态，整份编辑比较客户端读取的版本；库存扣减比较库存下限并在同一次写中递减。用更新条件和更新操作组成一条命令。单纯给计数器加数可直接 `inc`。

```java
import com.mongoplus.annotation.ID;
import com.mongoplus.annotation.collection.CollectionName;
import com.mongoplus.conditions.update.UpdateWrapper;
import com.mongoplus.mapper.MongoMapper;
import com.mongoplus.repository.IRepository;

public class OrderWrites {
    @CollectionName("jobs")
    public static class Order {
        @ID public Integer id;
        public String state, worker, title;
        public Integer revision;
        public Integer getId() { return id; }
        public String getState() { return state; }
        public String getWorker() { return worker; }
        public String getTitle() { return title; }
        public Integer getRevision() { return revision; }
    }

    static boolean claim(MongoMapper<Order> orders, int id, String worker) {
        UpdateWrapper<Order> change = new UpdateWrapper<Order>()
            .eq(Order::getId, id).eq(Order::getState, "OPEN")
            .set(Order::getState, "CLAIMED").set(Order::getWorker, worker);
        return orders.getBaseMapper().updateOne(change, Order.class, null);
    }

    static boolean edit(IRepository<Order> orders, int id, int seen, String title) {
        return orders.lambdaUpdate().eq(Order::getId, id).eq(Order::getRevision, seen)
            .set(Order::getTitle, title).inc(Order::getRevision, 1).updateOne();
    }

    static boolean discardDraft(IRepository<Order> orders, int id) {
        return orders.lambdaUpdate().eq(Order::getId, id)
            .eq(Order::getState, "DRAFT").removeOne();
    }
}
```

`discardDraft` 只删除一条匹配的草稿。已有 `MongoMapper<Order>` 时可把相同条件放进 `UpdateWrapper<Order>`，调用 `orders.getBaseMapper().removeOne(filter, Order.class)`。仅按主键删除可用 `orders.removeById(id)`。启用了逻辑删除时核对实际写入方式。

这里 `revision` 是应用自己维护的整数，没有启用对该字段的版本插件。期望的原生更新为 `updateOne({_id:id, revision:seen}, {$set:{title:title}, $inc:{revision:1}})`。同一旧版本提交两次应只有一次生效，并保持其他字段原值。`BaseMapper.updateOne(UpdateChainWrapper<?,?>, Class<?>, UpdateOptions)` 和有绑定的更新链可限定单条。普通 `MongoMapper.update(wrapper)`、链上 `update()` 可能修改多条，用于批量操作时先核对筛选范围。包装后的布尔值取决于实际修改；普通同值写可能为 false，不能普遍解释为版本冲突。上例让每次成功都有状态或版本变化。

### 框架管理实体版本

若项目使用标准实体编辑流，可给字段加 `com.mongoplus.annotation.collection.Version`，注册 `OptimisticLockerInterceptor` 为高级拦截器。在 Boot 中可暴露一个 `OptimisticLockerInterceptor` Bean。如下在已注册、已识别的实体集合上提交**用户读到的旧版本**。调用时使用与库中一致的 ID 类型。

```java
import com.mongoplus.annotation.ID;
import com.mongoplus.annotation.collection.CollectionName;
import com.mongoplus.annotation.collection.Version;
import com.mongoplus.conditions.query.QueryWrapper;
import com.mongoplus.mapper.BaseMapper;

@CollectionName("drafts")
public class Draft {
    @ID public String id;
    public String getId() { return id; }
    @Version public Integer version;
    public String title;

    boolean saveEdit(BaseMapper mapper) {
        if (id == null || version == null) throw new IllegalArgumentException("ID and version required");
        return mapper.updateOne(this, new QueryWrapper<Draft>().eq(Draft::getId, id), null);
    }
}
```

本版本插件从更新的 `$set` 读取整数版本，将旧值移入过滤条件，用 `$inc` 推进版本。插入时可把缺失的版本初始化为 0。实体及其无参构造器须能被框架反射访问，示例将 Draft 声明为 public。缺失旧版本时，默认配置可跳过补版本谓词，业务入口应拒绝缺失版本，或配置 setVersionIsNullException。显式处理失败或配置的异常，重新读取、比较差异，让业务决定合并。不要在提交前把旧版本替换成最新值后原样重试。Wrapper-only、原始 BSON、不同 bulk model 是否受插件保护要逐条核验；手写 CAS 与插件不要同时管理同一字段。版本校验解决旧快照覆盖；同一业务请求重复扣款还要请求唯一键/幂等记录。多文档全成全败见 [事务与路由](transactions-routing.md)。

依据 · `UpdateWrapper` · `LambdaUpdateChainWrapper` · `AbstractBaseMapper` · `ChainUpdate` · `OptimisticLockerInterceptor` · `Version` · [官方乐观锁](https://mongoplus.com/docs/optimisticLocker.html)
<!-- COMPLETE_COVERAGE -->
## 整条替换时的版本字段

`OptimisticLockerInterceptor` 为 `replace` 和 `findOneAndReplace` 提供单独分支。从替换文档读取旧整数版本，在过滤条件中校验旧值，并把递增后的版本直接写入替换文档。不要给替换体再拼 `$inc`。缺失版本时检查 `setVersionIsNullException` 的配置。替换与普通更新分别测试版本冲突、无变化和 upsert。

## 更新操作与执行保障

| 业务意图 | MongoPlus操作 | 特别边界 |
|---|---|---|
| 设置/清空/移除/更名 | set、unset、rename | set null和unset不同；实体ignoreNull会影响实体更新 |
| 当前日期 | currentDate | Date/Timestamp按CurrentDateType和重载检查 |
| 原子数值 | inc/mul/min/max | 上下限写在同一次filter里；$min/$max不是Java先读后算 |
| 数组追加/去重 | push/addToSet，ConditionOperators.each系列、PushOptions | each/position/slice/sort值体形状不同；两个PushOptions包名有兼容入口 |
| 数组弹出/删除 | pop/pull/pullAll | pull值与条件wrapper不互推；pullAll是多个精确元素而非任意谓词 |
| 自定义更新体 | updateCustom | 明确更新运算符文档，不能把pipeline更新数组冒充普通update文档 |
| 乐观锁 | @Version + OptimisticLockerInterceptor | 实体版本读取、空版本异常、失败异常、autoInc、enableRetry逐项配置 |
| 重试结果 | Retry/UpdateRetryResult | 自动重试不能掩盖用户旧快照冲突，也不替代业务幂等 |
| 防空条件 | BlockAttackInnerListener、block-attack-inner | Driver命令监听边界；不等于细粒度授权；启用后实测空filter update/delete |

乐观锁从实体元数据和更新内容识别版本，Wrapper-only、bulk原始model、直接Driver分别验证。空条件保护默认关闭；配置入口见[配置](configuration.md)，不要在Skill里悄悄给所有应用开启插件。精确重载在[更新API](api/update.md)。

## 删除匹配的数组元素

`pull(getter, value)` 的第一个参数是数组字段。下面先用元素类型的 `QueryWrapper` 组合条件，再取出元素谓词交给 `pull`。目标是从指定订单中移除 SKU 为 X 且数量至少为 2 的明细。不要把整个谓词作为数组字段的 `eq` 比较值。

```java
import com.mongoplus.annotation.ID;
import com.mongoplus.annotation.collection.CollectionName;
import com.mongoplus.conditions.query.QueryWrapper;
import com.mongoplus.conditions.update.UpdateWrapper;
import java.util.List;

public class RemoveQualifiedItems {
    @CollectionName("carts")
    public static class Cart {
        @ID public Integer id;
        public List<Item> items;
        public Integer getId() { return id; }
        public List<Item> getItems() { return items; }
    }
    public static class Item {
        public String sku;
        public Integer qty;
        public String getSku() { return sku; }
        public Integer getQty() { return qty; }
    }
    static UpdateWrapper<Cart> remove(int id) {
        QueryWrapper<Item> element = new QueryWrapper<Item>()
            .eq(Item::getSku, "X").gte(Item::getQty, 2);
        return new UpdateWrapper<Cart>().eq(Cart::getId, id)
            .pull(Cart::getItems, element.buildCondition().getCondition());
    }
}
```

执行时把返回的更新条件交给 `BaseMapper.updateOne(change, Cart.class, null)`。核对实发的 `$pull` 体，确保没有给元素谓词再包一层数组字段。`pull(Wrapper<?>)` 是不同的重载，不要直接把上例的 `element` 传进去。

<!-- CAPABILITY_ROWS -->
## 对应盘点项

- **C030 更新Wrapper与绑定更新链**：`UpdateWrapper`, `LambdaUpdateChainWrapper`。
- **C031 set-unset-rename-currentDate**：`Set`, `Unset`, `Rename`, `CurrentDate`。
- **C032 inc-mul-min-max与原子更新**：`Inc`, `Mul`, `Min`, `Max`。
- **C033 push-addToSet-pop-pull-pullAll**：`Push`, `AddToSet`, `Pop`, `Pull`, `PullAll`, `PushOptions`。
- **C034 updateOne-updateMany与Options**：`BaseMapper#updateOne`, `BaseMapper#update`。
- **C035 乐观锁版本与重试**：`OptimisticLockerInterceptor`, `Retry`, `UpdateRetryResult`。
- **C036 空条件更新删除保护**：`BlockAttackInnerListener`。
- **C108 按条件只删除一条**：`ChainUpdate#removeOne`, `BaseMapper#removeOne`。

源码位置和注册/限制见[能力矩阵](../capabilities.md)；精确重载见[分族签名](api/index.md)；未逐一运行的重载保持UNVERIFIED。
