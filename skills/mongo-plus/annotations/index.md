# 公开注解目录

43 种注解，44 处声明。Boot 与 Solon 的 `@Mongo` 位于不同模块，`@MongoMapperScan` 来自公共 Boot 模块。每项都包含默认值和可独立编译的声明示例。标有 `@Target({})` 的注解只能作为其他注解的成员使用。

| 注解 | 完整类名 | 模块 | 详情 |
|---|---|---|---|
| @CollectionField | `com.mongoplus.annotation.collection.CollectionField` | mongo-plus-annotation | [属性、注册和示例](mapping.md#collectionfield) |
| @CollectionLogic | `com.mongoplus.annotation.collection.CollectionLogic` | mongo-plus-annotation | [属性、注册和示例](mapping.md#collectionlogic) |
| @CollectionName | `com.mongoplus.annotation.collection.CollectionName` | mongo-plus-annotation | [属性、注册和示例](mapping.md#collectionname) |
| @DBRef | `com.mongoplus.annotation.collection.DBRef` | mongo-plus-annotation | [属性、注册和示例](mapping.md#dbref) |
| @Desensitization | `com.mongoplus.annotation.comm.Desensitization` | mongo-plus-annotation | [属性、注册和示例](field-processing.md#desensitization) |
| @EnumValue | `com.mongoplus.annotation.comm.EnumValue` | mongo-plus-annotation | [属性、注册和示例](mapping.md#enumvalue) |
| @ExtraFields | `com.mongoplus.annotation.collection.ExtraFields` | mongo-plus-annotation | [属性、注册和示例](mapping.md#extrafields) |
| @FieldBind | `com.mongoplus.annotation.collection.FieldBind` | mongo-plus-annotation | [属性、注册和示例](mapping.md#fieldbind) |
| @FieldEncrypt | `com.mongoplus.annotation.comm.FieldEncrypt` | mongo-plus-annotation | [属性、注册和示例](field-processing.md#fieldencrypt) |
| @ID | `com.mongoplus.annotation.ID` | mongo-plus-annotation | [属性、注册和示例](mapping.md#id) |
| @IgnoreLogic | `com.mongoplus.annotation.logice.IgnoreLogic` | mongo-plus-annotation | [属性、注册和示例](routing-isolation.md#ignorelogic) |
| @IgnoreTenant | `com.mongoplus.annotation.tenant.IgnoreTenant` | mongo-plus-annotation | [属性、注册和示例](routing-isolation.md#ignoretenant) |
| @Mongo | `com.mongoplus.annotation.mapper.Mongo` | mongo-plus-boot, mongo-plus-solon-plugin | [属性、注册和示例](integration.md#mongo) |
| @MongoCompoundIndex | `com.mongoplus.annotation.index.MongoCompoundIndex` | mongo-plus-annotation | [属性、注册和示例](indexes.md#mongocompoundindex) |
| @MongoCompoundIndexes | `com.mongoplus.annotation.index.MongoCompoundIndexes` | mongo-plus-annotation | [属性、注册和示例](indexes.md#mongocompoundindexes) |
| @MongoDs | `com.mongoplus.annotation.datasource.MongoDs` | mongo-plus-annotation | [属性、注册和示例](routing-isolation.md#mongods) |
| @MongoGeoIndex | `com.mongoplus.annotation.index.MongoGeoIndex` | mongo-plus-annotation | [属性、注册和示例](indexes.md#mongogeoindex) |
| @MongoHashIndex | `com.mongoplus.annotation.index.MongoHashIndex` | mongo-plus-annotation | [属性、注册和示例](indexes.md#mongohashindex) |
| @MongoIndex | `com.mongoplus.annotation.index.MongoIndex` | mongo-plus-annotation | [属性、注册和示例](indexes.md#mongoindex) |
| @MongoIndexDs | `com.mongoplus.annotation.index.MongoIndexDs` | mongo-plus-annotation | [属性、注册和示例](indexes.md#mongoindexds) |
| @MongoMapperScan | `com.mongoplus.annotation.MongoMapperScan` | mongo-plus-boot | [属性、注册和示例](integration.md#mongomapperscan) |
| @MongoReadPreference | `com.mongoplus.annotation.transactional.MongoReadPreference` | mongo-plus-annotation | [属性、注册和示例](routing-isolation.md#mongoreadpreference) |
| @MongoSearchField | `com.mongoplus.annotation.index.search.MongoSearchField` | mongo-plus-annotation | [属性、注册和示例](search.md#mongosearchfield) |
| @MongoSearchFields | `com.mongoplus.annotation.index.search.MongoSearchFields` | mongo-plus-annotation | [属性、注册和示例](search.md#mongosearchfields) |
| @MongoSearchIndex | `com.mongoplus.annotation.index.search.MongoSearchIndex` | mongo-plus-annotation | [属性、注册和示例](search.md#mongosearchindex) |
| @MongoSearchIndexes | `com.mongoplus.annotation.index.search.MongoSearchIndexes` | mongo-plus-annotation | [属性、注册和示例](search.md#mongosearchindexes) |
| @MongoSearchSort | `com.mongoplus.annotation.index.search.MongoSearchSort` | mongo-plus-annotation | [属性、注册和示例](search.md#mongosearchsort) |
| @MongoSearchSorts | `com.mongoplus.annotation.index.search.MongoSearchSorts` | mongo-plus-annotation | [属性、注册和示例](search.md#mongosearchsorts) |
| @MongoSearchStoredSource | `com.mongoplus.annotation.index.search.MongoSearchStoredSource` | mongo-plus-annotation | [属性、注册和示例](search.md#mongosearchstoredsource) |
| @MongoSearchSynonym | `com.mongoplus.annotation.index.search.MongoSearchSynonym` | mongo-plus-annotation | [属性、注册和示例](search.md#mongosearchsynonym) |
| @MongoTextIndex | `com.mongoplus.annotation.index.MongoTextIndex` | mongo-plus-annotation | [属性、注册和示例](indexes.md#mongotextindex) |
| @MongoTransactional | `com.mongoplus.annotation.transactional.MongoTransactional` | mongo-plus-annotation | [属性、注册和示例](routing-isolation.md#mongotransactional) |
| @MongoVectorField | `com.mongoplus.annotation.index.vector.MongoVectorField` | mongo-plus-annotation | [属性、注册和示例](vector.md#mongovectorfield) |
| @MongoVectorFields | `com.mongoplus.annotation.index.vector.MongoVectorFields` | mongo-plus-annotation | [属性、注册和示例](vector.md#mongovectorfields) |
| @MongoVectorHnswOptions | `com.mongoplus.annotation.index.vector.MongoVectorHnswOptions` | mongo-plus-annotation | [属性、注册和示例](vector.md#mongovectorhnswoptions) |
| @MongoVectorIndex | `com.mongoplus.annotation.index.vector.MongoVectorIndex` | mongo-plus-annotation | [属性、注册和示例](vector.md#mongovectorindex) |
| @MongoVectorIndexes | `com.mongoplus.annotation.index.vector.MongoVectorIndexes` | mongo-plus-annotation | [属性、注册和示例](vector.md#mongovectorindexes) |
| @MongoVectorStoredSource | `com.mongoplus.annotation.index.vector.MongoVectorStoredSource` | mongo-plus-annotation | [属性、注册和示例](vector.md#mongovectorstoredsource) |
| @NonNull | `com.mongoplus.annotation.comm.NonNull` | mongo-plus-annotation | [属性、注册和示例](field-processing.md#nonnull) |
| @Nullable | `com.mongoplus.annotation.comm.Nullable` | mongo-plus-annotation | [属性、注册和示例](field-processing.md#nullable) |
| @SensitiveWord | `com.mongoplus.annotation.SensitiveWord` | mongo-plus-sensitive-word | [属性、注册和示例](field-processing.md#sensitiveword) |
| @TimeSeries | `com.mongoplus.annotation.collection.TimeSeries` | mongo-plus-annotation | [属性、注册和示例](mapping.md#timeseries) |
| @Version | `com.mongoplus.annotation.collection.Version` | mongo-plus-annotation | [属性、注册和示例](mapping.md#version) |

`MongoSearchField.dimensions` 已弃用。事务的读取偏好见 `MongoTransactional.preference`。单独在方法上使用 `@MongoReadPreference` 的路由行为尚未确认。`NonNull` 和 `Nullable` 只提供类型提示。
