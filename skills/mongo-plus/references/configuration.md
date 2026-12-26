# 配置、连接池、TLS与配置加密

Boot3/4的配置绑定在MongoPlusPropertyConfiguration；Core使用Configuration及BaseProperty，Solon由插件接线。配置字段的存在不等于所有容器都消费；默认值、URI优先级与运行状态分开核对。

| 前缀 | 绑定类型 | 用途 |
|---|---|---|
| mongo-plus.data.mongodb | MongoDBConnectProperty extends BaseProperty | 连接与slaveDataSource列表 |
| mongo-plus.configuration | MongoDBConfigurationProperty | 扫描、索引、时序、ID等 |
| mongo-plus.configuration.collection | MongoDBCollectionProperty | 集合命名、防空条件监听 |
| mongo-plus.configuration.field | MongoDBFieldProperty | 驼峰转换、null |
| mongo-plus.configuration.logic | MongoLogicDelProperty extends LogicProperty | 逻辑删除 |
| mongo-plus.log | MongoDBLogProperty | 命令格式、异步输出、监听器顺序 |
| mongo-plus.encryptor | MongoEncryptorProperty | 字段加密默认密钥 |
| mongo-plus.spring | MongoSpringProperty | transaction / overrideMongoClient |

## Spring Boot 如何开启命令日志

将 `com.mongoplus.mapper` 的日志级别设为 DEBUG，再启动应用。自动配置在初始化时检查这一类别。需要输出原始命令时将 `shell` 改成 false。

```yaml
logging:
  level:
    com.mongoplus.mapper: DEBUG
mongo-plus:
  log:
    shell: true
    log-async: false
    log-order: 0
```

`shell` 控制输出格式，`log-async` 控制日志处理线程，`log-order` 决定监听器顺序。异步打印不会让数据库调用异步执行。Core 手动接入用 `Configuration.builder().log()` 或 `.log(false)`，后者注册输出原始命令的监听器。字段值可能进入日志，排查后按需恢复日志级别。详见[监听器](events.md)。

Solon 插件的 `MongoPlusConfiguration` 使用 `@Inject("${mongo-plus}")` 注入日志属性，接入时单独核对插件的配置绑定。上面的 YAML 适用于 Spring Boot。

## 连接与环境配置

`UrlJoint.jointMongoUrl()`遇到非空url直接返回，独立host/port/TLS/池字段不会再被拼接；不要同时设置两套后假定覆盖顺序。推荐在已有URI上明确所需Driver选项并核验MongoClientSettings。各BaseProperty字段以下逐一列出，不能把Driver所有URI能力都说成框架有独立配置。

TLS涉及tls/ssl、tlsInsecure、tlsAllowInvalidHostnames、clientKeyStore/jks/keyPassword等；实际证书加载与MongoClient创建在ConnectMongoDB，真实握手未执行就标NOT_RUN。读偏好、认证、压缩、retryWrites/Reads、uuidRepresentation、超时、连接池均需Driver和部署匹配。retryWrites不是业务层重试或乐观锁冲突重试。

环境配置加密由Starter EncryptionPostProcessor提供：读取mpw.key，检测`${ENC:密文}`，AES解密包装OriginTrackedMapPropertySource。它与@FieldEncrypt独立；不是任意PropertySource都被替换，也不自动隐藏日志中已经输出的值。密钥不写进参考文档。

已声明但消费受限：lazyDataSource未确认实际惰性连接消费者；SensitiveWordConfigurationProperty.ignoreChar当前未控制specialChars忽略器。这两项标UNVERIFIED，不提供假定生效的示例。

## 当前配置字段与默认值

以下列出字段声明。未初始化的引用类型默认为 null，基本类型遵循 Java 默认值。

### BaseProperty

`import com.mongoplus.model.BaseProperty;`；`mongo-plus-core/src/main/java/com/mongoplus/model/BaseProperty.java`。

| 字段（配置使用kebab-case） | Java类型 | 默认声明 |
|---|---|---|
| `url` | `String` | `未初始化` |
| `srv` | `boolean` | `false` |
| `host` | `String` | `未初始化` |
| `port` | `String` | `未初始化` |
| `database` | `String` | `未初始化` |
| `username` | `String` | `未初始化` |
| `password` | `String` | `未初始化` |
| `authenticationDatabase` | `String` | `未初始化` |
| `position` | `Integer` | `Integer.MIN_VALUE` |
| `minPoolSize` | `Integer` | `未初始化` |
| `maxPoolSize` | `Integer` | `未初始化` |
| `waitQueueTimeoutMS` | `Integer` | `未初始化` |
| `serverSelectionTimeoutMS` | `Integer` | `未初始化` |
| `localThresholdMS` | `Integer` | `未初始化` |
| `heartbeatFrequencyMS` | `Integer` | `未初始化` |
| `replicaSet` | `String` | `未初始化` |
| `ssl` | `Boolean` | `未初始化` |
| `clientKeyStore` | `String` | `未初始化` |
| `jks` | `String` | `未初始化` |
| `keyPassword` | `String` | `未初始化` |
| `invalidHostNameAllowed` | `boolean` | `false` |
| `tls` | `Boolean` | `未初始化` |
| `tlsInsecure` | `Boolean` | `未初始化` |
| `tlsAllowInvalidHostnames` | `Boolean` | `未初始化` |
| `connectTimeoutMS` | `Integer` | `未初始化` |
| `socketTimeoutMS` | `Integer` | `未初始化` |
| `maxIdleTimeMS` | `Integer` | `未初始化` |
| `maxLifeTimeMS` | `Integer` | `未初始化` |
| `journal` | `Boolean` | `未初始化` |
| `w` | `String` | `未初始化` |
| `wtimeoutMS` | `Integer` | `未初始化` |
| `readPreference` | `String` | `未初始化` |
| `readPreferenceTags` | `String` | `未初始化` |
| `maxStalenessSeconds` | `Integer` | `未初始化` |
| `authMechanism` | `String` | `未初始化` |
| `authSource` | `String` | `未初始化` |
| `authMechanismProperties` | `String` | `未初始化` |
| `appName` | `String` | `未初始化` |
| `compressors` | `String` | `未初始化` |
| `zlibCompressionLevel` | `Integer` | `未初始化` |
| `retryWrites` | `Boolean` | `未初始化` |
| `retryReads` | `Boolean` | `未初始化` |
| `uuidRepresentation` | `String` | `未初始化` |
| `directConnection` | `Boolean` | `未初始化` |
| `maxConnecting` | `Integer` | `未初始化` |
| `srvServiceName` | `String` | `未初始化` |

### MongoDBConnectProperty

`import com.mongoplus.property.MongoDBConnectProperty;`；`mongo-plus-core/src/main/java/com/mongoplus/property/MongoDBConnectProperty.java`。

| 字段（配置使用kebab-case） | Java类型 | 默认声明 |
|---|---|---|
| `slaveDataSource` | `List<SlaveDataSource>` | `未初始化` |

### MongoDBConfigurationProperty

`import com.mongoplus.property.MongoDBConfigurationProperty;`；`mongo-plus-core/src/main/java/com/mongoplus/property/MongoDBConfigurationProperty.java`。

| 字段（配置使用kebab-case） | Java类型 | 默认声明 |
|---|---|---|
| `banner` | `Boolean` | `true` |
| `autoIdCollectionName` | `String` | `未初始化` |
| `ikun` | `Boolean` | `false` |
| `autoConvertObjectId` | `Boolean` | `true` |
| `objectIdConvertType` | `Boolean` | `false` |
| `autoCreateIndex` | `Boolean` | `false` |
| `autoCreateTimeSeries` | `Boolean` | `false` |
| `autoScanPackages` | `List<String>` | `未初始化` |
| `lazyDataSource` | `Boolean` | `false` |

### MongoDBCollectionProperty

`import com.mongoplus.property.MongoDBCollectionProperty;`；`mongo-plus-core/src/main/java/com/mongoplus/property/MongoDBCollectionProperty.java`。

| 字段（配置使用kebab-case） | Java类型 | 默认声明 |
|---|---|---|
| `mappingStrategy` | `CollectionNameConvertEnum` | `CollectionNameConvertEnum.ALL_CHAR_LOWERCASE` |
| `blockAttackInner` | `Boolean` | `false` |
| `blockAttackInnerOrder` | `int` | `1` |

### MongoDBFieldProperty

`import com.mongoplus.property.MongoDBFieldProperty;`；`mongo-plus-core/src/main/java/com/mongoplus/property/MongoDBFieldProperty.java`。

| 字段（配置使用kebab-case） | Java类型 | 默认声明 |
|---|---|---|
| `camelToUnderline` | `Boolean` | `false` |
| `ignoringNull` | `Boolean` | `true` |

### MongoLogicDelProperty

`import com.mongoplus.property.MongoLogicDelProperty;`；`mongo-plus-core/src/main/java/com/mongoplus/property/MongoLogicDelProperty.java`。

| 字段（配置使用kebab-case） | Java类型 | 默认声明 |
|---|---|---|
| 继承字段 | 见父配置类 | 见父配置类 |

### LogicProperty

`import com.mongoplus.model.LogicProperty;`；`mongo-plus-core/src/main/java/com/mongoplus/model/LogicProperty.java`。

| 字段（配置使用kebab-case） | Java类型 | 默认声明 |
|---|---|---|
| `open` | `Boolean` | `false` |
| `autoFill` | `Boolean` | `false` |
| `logicDeleteField` | `String` | `未初始化` |
| `logicDeleteValue` | `String` | `"1"` |
| `logicNotDeleteValue` | `String` | `"0"` |
| `logicDataType` | `LogicDataType` | `LogicDataType.DEFAULT` |

### MongoEncryptorProperty

`import com.mongoplus.property.MongoEncryptorProperty;`；`mongo-plus-core/src/main/java/com/mongoplus/property/MongoEncryptorProperty.java`。

| 字段（配置使用kebab-case） | Java类型 | 默认声明 |
|---|---|---|
| `privateKey` | `String` | `未初始化` |
| `publicKey` | `String` | `未初始化` |
| `key` | `String` | `未初始化` |

### MongoSpringProperty

`import com.mongoplus.property.MongoSpringProperty;`；`mongo-plus-core/src/main/java/com/mongoplus/property/MongoSpringProperty.java`。

| 字段（配置使用kebab-case） | Java类型 | 默认声明 |
|---|---|---|
| `transaction` | `Boolean` | `false` |
| `overrideMongoClient` | `Boolean` | `true` |

### MongoDBLogProperty

`import com.mongoplus.property.MongoDBLogProperty;`；`mongo-plus-core/src/main/java/com/mongoplus/property/MongoDBLogProperty.java`。

| 字段（配置使用kebab-case） | Java类型 | 默认声明 |
|---|---|---|
| `shell` | `Boolean` | `true` |
| `logAsync` | `Boolean` | `false` |
| `logOrder` | `int` | `0` |

### SensitiveWordConfigurationProperty

`import com.mongoplus.property.SensitiveWordConfigurationProperty;`；`mongo-plus-core/src/main/java/com/mongoplus/property/SensitiveWordConfigurationProperty.java`。

| 字段（配置使用kebab-case） | Java类型 | 默认声明 |
|---|---|---|
| `sensitiveType` | `SensitiveType` | `SensitiveType.LOCAL` |
| `ignoreCase` | `boolean` | `true` |
| `ignoreWidth` | `boolean` | `true` |
| `ignoreNumStyle` | `boolean` | `true` |
| `ignoreChineseStyle` | `boolean` | `true` |
| `ignoreEnglishStyle` | `boolean` | `true` |
| `ignoreRepeat` | `boolean` | `false` |
| `ignoreChar` | `boolean` | `false` |
| `enableNumCheck` | `boolean` | `false` |
| `enableEmailCheck` | `boolean` | `false` |
| `enableUrlCheck` | `boolean` | `false` |
| `enableIpv4Check` | `boolean` | `false` |

<!-- CAPABILITY_ROWS -->
## 对应盘点项

- **C094 连接池TLS认证UUID与URI**：`BaseProperty`, `UrlJoint`, `OverridableUuidRepresentationCodecProvider`。
- **C095 配置模型优先级与绑定**：`MongoDBConnectProperty`, `MongoDBConfigurationProperty`, `MongoDBFieldProperty`, `MongoSpringProperty`。
- **C096 配置加密环境后处理**：`EncryptionPostProcessor`。
- **C104 命令日志开关、异步打印与 Shell 格式**：`MongoDBLogProperty`, `LogListener`, `MongoShellConverter#toShell`, `Configuration#log`。

源码位置和注册/限制见[能力矩阵](../capabilities.md)；精确重载见[分族签名](api/index.md)；未逐一运行的重载保持UNVERIFIED。
