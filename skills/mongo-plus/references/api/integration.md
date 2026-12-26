# 当前公开API签名：integration

这些是本次AST提取的声明签名，用于import、泛型和重载选择；不是各方法已经运行的证明。不含方法体，不替代[业务专题](../verification.md)中的真实命令验证。

## com.mongoplus.annotation.SpelAnnotationSupport · mongo-plus-boot

`import com.mongoplus.annotation.SpelAnnotationSupport;`

声明 `mongo-plus-boot/src/main/java/com/mongoplus/annotation/SpelAnnotationSupport.java:19`。类型：CLASS；类型参数 `无`；继承或实现 `无显式声明`。

参数类型的原声明import（含Driver值类型，通配符按对应包解析）：

```text
import com.mongoplus.toolkit.StringUtils;
import org.springframework.context.ApplicationContext;
import org.springframework.context.expression.BeanFactoryResolver;
import org.springframework.core.DefaultParameterNameDiscoverer;
import org.springframework.core.ParameterNameDiscoverer;
import org.springframework.expression.ExpressionParser;
import org.springframework.expression.spel.standard.SpelExpressionParser;
import org.springframework.expression.spel.support.StandardEvaluationContext;
import java.util.function.Function;
```

公开声明签名（interface成员隐含public；static/default保留）：

```text
(无直接声明的公开方法；检查继承接口)
```

## com.mongoplus.config.MongoPlusAutoConfigurationSupport · mongo-plus-boot

`import com.mongoplus.config.MongoPlusAutoConfigurationSupport;`

声明 `mongo-plus-boot/src/main/java/com/mongoplus/config/MongoPlusAutoConfigurationSupport.java:55`。类型：CLASS；类型参数 `无`；继承或实现 `InitializingBean`。

参数类型的原声明import（含Driver值类型，通配符按对应包解析）：

```text
import com.mongoplus.annotation.collection.CollectionName;
import com.mongoplus.annotation.collection.TimeSeries;
import com.mongoplus.aware.Aware;
import com.mongoplus.cache.global.ConversionCache;
import com.mongoplus.cache.global.HandlerCache;
import com.mongoplus.cache.global.ListenerCache;
import com.mongoplus.cache.global.MappingCache;
import com.mongoplus.domain.MongoPlusConvertException;
import com.mongoplus.handlers.CollectionNameHandler;
import com.mongoplus.handlers.IdGenerateHandler;
import com.mongoplus.handlers.MetaObjectHandler;
import com.mongoplus.handlers.TenantHandler;
import com.mongoplus.handlers.collection.AnnotationOperate;
import com.mongoplus.incrementer.IdentifierGenerator;
import com.mongoplus.incrementer.id.AbstractIdGenerateHandler;
import com.mongoplus.incrementer.id.IdWorker;
import com.mongoplus.interceptor.AdvancedInterceptor;
import com.mongoplus.interceptor.AdvancedInterceptorChain;
import com.mongoplus.interceptor.Interceptor;
import com.mongoplus.interceptor.InterceptorChain;
import com.mongoplus.interceptor.business.DynamicCollectionNameInterceptor;
import com.mongoplus.interceptor.business.TenantInterceptor;
import com.mongoplus.listener.Listener;
import com.mongoplus.listener.business.BlockAttackInnerListener;
import com.mongoplus.listener.business.LogListener;
import com.mongoplus.logging.Log;
import com.mongoplus.logging.LogFactory;
import com.mongoplus.logic.LogicNamespaceAware;
import com.mongoplus.manager.MongoPlusClient;
import com.mongoplus.mapper.BaseMapper;
import com.mongoplus.mapper.MongoMapper;
import com.mongoplus.mapper.MongoMapperImpl;
import com.mongoplus.property.*;
import com.mongoplus.scanner.MongoEntityScanner;
import com.mongoplus.strategy.conversion.ConversionStrategy;
import com.mongoplus.strategy.mapping.MappingStrategy;
import com.mongoplus.toolkit.AutoUtil;
import com.mongoplus.toolkit.CollUtil;
import org.springframework.aop.framework.AopProxyUtils;
import org.springframework.beans.factory.InitializingBean;
import org.springframework.boot.autoconfigure.AutoConfigurationPackages;
import org.springframework.context.ApplicationContext;
import java.lang.reflect.ParameterizedType;
import java.lang.reflect.Type;
import java.util.*;
```

公开声明签名（interface成员隐含public；static/default保留）：

```text
public void init();
@Override @SuppressWarnings("rawtypes") public void afterPropertiesSet();
public void setAware();
public void collectionNameConvert();
public void autoCreateTimeSeries();
public void autoCreateIndexes();
public List<String> getPackages();
public void setIdGenerateHandler();
```

## com.mongoplus.config.MongoPlusConfigurationSupport · mongo-plus-boot

`import com.mongoplus.config.MongoPlusConfigurationSupport;`

声明 `mongo-plus-boot/src/main/java/com/mongoplus/config/MongoPlusConfigurationSupport.java:53`。类型：CLASS；类型参数 `无`；继承或实现 `无显式声明`。

参数类型的原声明import（含Driver值类型，通配符按对应包解析）：

```text
import com.mongodb.TransactionOptions;
import com.mongodb.client.MongoClient;
import com.mongoplus.cache.codec.MongoPlusCodecCache;
import com.mongoplus.cache.global.DataSourceNameCache;
import com.mongoplus.cache.global.MongoPlusClientCache;
import com.mongoplus.cache.global.SimpleCache;
import com.mongoplus.codecs.MongoPlusCodec;
import com.mongoplus.conn.CollectionManager;
import com.mongoplus.constant.DataSourceConstant;
import com.mongoplus.datasource.MongoDataSourceAspect;
import com.mongoplus.enums.BannerType;
import com.mongoplus.factory.MongoClientFactory;
import com.mongoplus.handlers.collection.AnnotationHandler;
import com.mongoplus.handlers.collection.AnnotationOperate;
import com.mongoplus.logging.Log;
import com.mongoplus.logging.LogFactory;
import com.mongoplus.logic.MongoLogicIgnoreAspect;
import com.mongoplus.manager.DataSourceManager;
import com.mongoplus.manager.MongoPlusClient;
import com.mongoplus.mapper.BaseMapper;
import com.mongoplus.mapper.DefaultBaseMapperImpl;
import com.mongoplus.mapping.MappingMongoConverter;
import com.mongoplus.mapping.MongoConverter;
import com.mongoplus.mapping.SimpleTypeHolder;
import com.mongoplus.meta.MongoPlusBanner;
import com.mongoplus.meta.MongoPlusVersion;
import com.mongoplus.property.MongoDBConfigurationProperty;
import com.mongoplus.property.MongoDBConnectProperty;
import com.mongoplus.property.MongoDBLogProperty;
import com.mongoplus.tenant.TenantAspect;
import com.mongoplus.toolkit.CollUtil;
import com.mongoplus.transactional.MongoPlusTransactionalManager;
import com.mongoplus.transactional.MongoTransactionalAspect;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.ApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.transaction.PlatformTransactionManager;
import java.util.Arrays;
import java.util.LinkedHashMap;
import static com.mongoplus.toolkit.MongoUtil.getMongo;
```

公开声明签名（interface成员隐含public；static/default保留）：

```text
@Bean @ConditionalOnMissingBean public MongoClientFactory mongoClientFactory(ApplicationContext applicationContext);
@Bean @ConditionalOnMissingBean public MongoClient mongo(MongoClientFactory mongoClientFactory);
@Bean @ConditionalOnMissingBean(MongoPlusClient.class) public MongoPlusClient mongoPlusClient(MongoClient mongo, MongoClientFactory mongoClientFactory);
@Bean @ConditionalOnMissingBean(SimpleTypeHolder.class) public SimpleTypeHolder simpleTypeHolder();
@Bean @ConditionalOnMissingBean(MongoConverter.class) public MongoConverter mongoConverter();
@Bean @ConditionalOnMissingBean(BaseMapper.class) public BaseMapper mongoBaseMapper(MongoPlusClient mongoPlusClient, MongoConverter mongoConverter);
@Bean("mongoTransactionalAspect") @ConditionalOnMissingBean public MongoTransactionalAspect mongoTransactionalAspect(TransactionOptions transactionOptions, @Qualifier("mongoPlusTransactionalManager") ObjectProvider<PlatformTransactionManager> transactionManagerProvider);
@Bean("transactionOptions") @ConditionalOnMissingBean public TransactionOptions transactionOptions();
@Bean("mongoDataSourceAspect") @ConditionalOnMissingBean public MongoDataSourceAspect mongoDataSourceAspect();
@Bean("mongoLogicIgnoreAspect") @ConditionalOnMissingBean public MongoLogicIgnoreAspect mongoLogicIgnoreAspect();
@Bean("tenantAspect") @ConditionalOnMissingBean public TenantAspect tenantAspect();
@Bean("dataSourceManager") @ConditionalOnMissingBean public DataSourceManager dataSourceManager(MongoPlusClient mongoPlusClient, MongoClientFactory mongoClientFactory);
```

## com.mongoplus.config.MongoPlusPropertyConfiguration · mongo-plus-boot

`import com.mongoplus.config.MongoPlusPropertyConfiguration;`

声明 `mongo-plus-boot/src/main/java/com/mongoplus/config/MongoPlusPropertyConfiguration.java:15`。类型：CLASS；类型参数 `无`；继承或实现 `无显式声明`。

参数类型的原声明import（含Driver值类型，通配符按对应包解析）：

```text
import com.mongoplus.property.*;
import com.mongoplus.registry.MongoPlusRegistry;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
```

公开声明签名（interface成员隐含public；static/default保留）：

```text
@Bean("mongo-plus.data.mongodb-com.mongoplus.property.MongoDBConnectProperty") @ConditionalOnMissingBean(MongoDBConnectProperty.class) @ConfigurationProperties(prefix = "mongo-plus.data.mongodb") public MongoDBConnectProperty mongoDBConnectProperty();
@Bean("mongo-plus.configuration.collection-com.mongoplus.property.MongoDBCollectionProperty") @ConditionalOnMissingBean(MongoDBCollectionProperty.class) @ConfigurationProperties(prefix = "mongo-plus.configuration.collection") public MongoDBCollectionProperty mongoDBCollectionProperty();
@Bean("mongo-plus.configuration-com.mongoplus.property.MongoDBConfigurationProperty") @ConditionalOnMissingBean(MongoDBConfigurationProperty.class) @ConfigurationProperties(prefix = "mongo-plus.configuration") public MongoDBConfigurationProperty mongoDBConfigurationProperty();
@Bean("mongo-plus-com.mongoplus.property.MongoDBLogProperty") @ConditionalOnMissingBean(MongoDBLogProperty.class) @ConfigurationProperties(prefix = "mongo-plus.log") public MongoDBLogProperty mongoDBLogProperty();
@Bean("com.mongoplus.property.MongoDBFieldProperty") @ConditionalOnMissingBean(MongoDBFieldProperty.class) @ConfigurationProperties(prefix = "mongo-plus.configuration.field") public MongoDBFieldProperty mongoDBFieldProperty();
@Bean("com.mongoplus.property.MongoLogicDelProperty") @ConditionalOnMissingBean(MongoLogicDelProperty.class) @ConfigurationProperties(prefix = "mongo-plus.configuration.logic") public MongoLogicDelProperty mongoLogicDelProperty();
@Bean("mongoEncryptorProperty") @ConditionalOnMissingBean(MongoEncryptorProperty.class) @ConfigurationProperties(prefix = "mongo-plus.encryptor") public MongoEncryptorProperty mongoEncryptorProperty();
@Bean("com.mongoplus.property.MongoSpringProperty") @ConditionalOnMissingBean(MongoSpringProperty.class) @ConfigurationProperties(prefix = "mongo-plus.spring") public MongoSpringProperty mongoSpringProperty();
```

## com.mongoplus.datasource.MongoDataSourceAspect · mongo-plus-boot

`import com.mongoplus.datasource.MongoDataSourceAspect;`

声明 `mongo-plus-boot/src/main/java/com/mongoplus/datasource/MongoDataSourceAspect.java:29`。类型：CLASS；类型参数 `无`；继承或实现 `无显式声明`。

参数类型的原声明import（含Driver值类型，通配符按对应包解析）：

```text
import com.mongoplus.annotation.datasource.MongoDs;
import com.mongoplus.cache.global.DataSourceNameCache;
import com.mongoplus.domain.MongoPlusException;
import com.mongoplus.handlers.DataSourceHandler;
import com.mongoplus.toolkit.ClassTypeUtil;
import com.mongoplus.toolkit.StringUtils;
import org.aspectj.lang.ProceedingJoinPoint;
import org.aspectj.lang.annotation.Around;
import org.aspectj.lang.annotation.Aspect;
import org.aspectj.lang.reflect.MethodSignature;
import org.springframework.context.expression.MethodBasedEvaluationContext;
import org.springframework.core.annotation.AnnotationUtils;
import org.springframework.core.annotation.Order;
import org.springframework.expression.spel.support.StandardEvaluationContext;
import java.lang.reflect.Method;
import static com.mongoplus.annotation.SpelAnnotationSupport.EXPRESSION_PARSER;
import static com.mongoplus.annotation.SpelAnnotationSupport.PARAMETER_NAME_DISCOVERER;
```

公开声明签名（interface成员隐含public；static/default保留）：

```text
@Around("@within(com.mongoplus.annotation.datasource.MongoDs) || @annotation(com.mongoplus.annotation.datasource.MongoDs)") public Object manageDataSource(ProceedingJoinPoint joinPoint) throws Throwable;
```

## com.mongoplus.logic.MongoLogicIgnoreAspect · mongo-plus-boot

`import com.mongoplus.logic.MongoLogicIgnoreAspect;`

声明 `mongo-plus-boot/src/main/java/com/mongoplus/logic/MongoLogicIgnoreAspect.java:16`。类型：CLASS；类型参数 `无`；继承或实现 `无显式声明`。

参数类型的原声明import（含Driver值类型，通配符按对应包解析）：

```text
import com.mongoplus.annotation.logice.IgnoreLogic;
import com.mongoplus.manager.LogicManager;
import org.aspectj.lang.ProceedingJoinPoint;
import org.aspectj.lang.annotation.Around;
import org.aspectj.lang.annotation.Aspect;
import org.aspectj.lang.annotation.Pointcut;
import org.springframework.core.annotation.Order;
```

公开声明签名（interface成员隐含public；static/default保留）：

```text
@Around(value = "markIgnoreLogic() && @annotation(ignoreLogic)") public Object ignoreLogic(ProceedingJoinPoint joinPoint, IgnoreLogic ignoreLogic) throws Throwable;
```

## com.mongoplus.property.EncryptionPostProcessorSupport · mongo-plus-boot

`import com.mongoplus.property.EncryptionPostProcessorSupport;`

声明 `mongo-plus-boot/src/main/java/com/mongoplus/property/EncryptionPostProcessorSupport.java:19`。类型：CLASS；类型参数 `无`；继承或实现 `Ordered`。

参数类型的原声明import（含Driver值类型，通配符按对应包解析）：

```text
import com.mongoplus.domain.MongoPlusEncryptException;
import com.mongoplus.encryptor.AESExample;
import com.mongoplus.toolkit.StringUtils;
import org.springframework.boot.env.OriginTrackedMapPropertySource;
import org.springframework.boot.origin.Origin;
import org.springframework.boot.origin.OriginLookup;
import org.springframework.core.Ordered;
import org.springframework.core.env.ConfigurableEnvironment;
import org.springframework.core.env.MapPropertySource;
import org.springframework.core.env.MutablePropertySources;
```

公开声明签名（interface成员隐含public；static/default保留）：

```text
@Override public int getOrder();
public boolean detected(String property);
public String wrapper(String property);
public String unWrapper(String property);
```

## com.mongoplus.registrar.ClassPathMongoMapperScanner · mongo-plus-boot

`import com.mongoplus.registrar.ClassPathMongoMapperScanner;`

声明 `mongo-plus-boot/src/main/java/com/mongoplus/registrar/ClassPathMongoMapperScanner.java:22`。类型：CLASS；类型参数 `无`；继承或实现 `ClassPathBeanDefinitionScanner`。

参数类型的原声明import（含Driver值类型，通配符按对应包解析）：

```text
import com.mongoplus.annotation.comm.NonNull;
import com.mongoplus.logging.Log;
import com.mongoplus.logging.LogFactory;
import com.mongoplus.toolkit.CollUtil;
import org.springframework.aop.scope.ScopedProxyFactoryBean;
import org.springframework.aop.scope.ScopedProxyUtils;
import org.springframework.beans.factory.annotation.AnnotatedBeanDefinition;
import org.springframework.beans.factory.config.BeanDefinitionHolder;
import org.springframework.beans.factory.support.AbstractBeanDefinition;
import org.springframework.beans.factory.support.BeanDefinitionRegistry;
import org.springframework.beans.factory.support.RootBeanDefinition;
import org.springframework.context.annotation.ClassPathBeanDefinitionScanner;
import java.util.Optional;
import java.util.Set;
```

公开声明签名（interface成员隐含public；static/default保留）：

```text
public ClassPathMongoMapperScanner(BeanDefinitionRegistry registry);
public void setFactoryBean(Class<? extends MongoMapperFactoryBean> factoryBean);
public void handleBeanDefinition(Set<BeanDefinitionHolder> beanDefinitions);
```

## com.mongoplus.registrar.MongoMapperFactoryBean · mongo-plus-boot

`import com.mongoplus.registrar.MongoMapperFactoryBean;`

声明 `mongo-plus-boot/src/main/java/com/mongoplus/registrar/MongoMapperFactoryBean.java:13`。类型：CLASS；类型参数 `T`；继承或实现 `FactoryBean<T>, BeanFactoryAware`。

参数类型的原声明import（含Driver值类型，通配符按对应包解析）：

```text
import com.mongoplus.mapper.BaseMapper;
import com.mongoplus.proxy.MapperProxy;
import org.springframework.beans.BeansException;
import org.springframework.beans.factory.BeanFactory;
import org.springframework.beans.factory.BeanFactoryAware;
import org.springframework.beans.factory.FactoryBean;
```

公开声明签名（interface成员隐含public；static/default保留）：

```text
public Class<T> getMapperInterface();
public void setMapperInterface(Class<T> mapperInterface);
public MongoMapperFactoryBean();
public MongoMapperFactoryBean(Class<T> mapperInterface);
@Override @SuppressWarnings("unchecked") public T getObject();
@Override public Class<?> getObjectType();
@Override public void setBeanFactory(BeanFactory beanFactory) throws BeansException;
```

## com.mongoplus.registrar.MongoMapperScannerRegistrar · mongo-plus-boot

`import com.mongoplus.registrar.MongoMapperScannerRegistrar;`

声明 `mongo-plus-boot/src/main/java/com/mongoplus/registrar/MongoMapperScannerRegistrar.java:18`。类型：CLASS；类型参数 `无`；继承或实现 `ImportBeanDefinitionRegistrar`。

参数类型的原声明import（含Driver值类型，通配符按对应包解析）：

```text
import com.mongoplus.annotation.MongoMapperScan;
import com.mongoplus.annotation.comm.NonNull;
import com.mongoplus.mapper.MongoMapper;
import org.springframework.beans.factory.support.BeanDefinitionRegistry;
import org.springframework.context.annotation.ImportBeanDefinitionRegistrar;
import org.springframework.core.type.AnnotationMetadata;
import org.springframework.core.type.filter.AssignableTypeFilter;
import java.util.Map;
```

公开声明签名（interface成员隐含public；static/default保留）：

```text
@Override public void registerBeanDefinitions(AnnotationMetadata metadata, @NonNull BeanDefinitionRegistry registry);
```

## com.mongoplus.registrar.MongoMapperScannerRegistrar.MongoMapperTypeFilter · mongo-plus-boot

`import com.mongoplus.registrar.MongoMapperScannerRegistrar.MongoMapperTypeFilter;`

声明 `mongo-plus-boot/src/main/java/com/mongoplus/registrar/MongoMapperScannerRegistrar.java:42`。类型：CLASS；类型参数 `无`；继承或实现 `AssignableTypeFilter`。

参数类型的原声明import（含Driver值类型，通配符按对应包解析）：

```text
import com.mongoplus.annotation.MongoMapperScan;
import com.mongoplus.annotation.comm.NonNull;
import com.mongoplus.mapper.MongoMapper;
import org.springframework.beans.factory.support.BeanDefinitionRegistry;
import org.springframework.context.annotation.ImportBeanDefinitionRegistrar;
import org.springframework.core.type.AnnotationMetadata;
import org.springframework.core.type.filter.AssignableTypeFilter;
import java.util.Map;
```

公开声明签名（interface成员隐含public；static/default保留）：

```text
public MongoMapperTypeFilter();
```

## com.mongoplus.scanner.MongoEntityScanner · mongo-plus-boot

`import com.mongoplus.scanner.MongoEntityScanner;`

声明 `mongo-plus-boot/src/main/java/com/mongoplus/scanner/MongoEntityScanner.java:17`。类型：CLASS；类型参数 `无`；继承或实现 `无显式声明`。

参数类型的原声明import（含Driver值类型，通配符按对应包解析）：

```text
import com.mongoplus.toolkit.CollUtil;
import org.springframework.beans.factory.config.BeanDefinition;
import org.springframework.context.annotation.ClassPathScanningCandidateComponentProvider;
import org.springframework.core.type.filter.AnnotationTypeFilter;
import org.springframework.util.StringUtils;
import java.lang.annotation.Annotation;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
```

公开声明签名（interface成员隐含public；static/default保留）：

```text
public MongoEntityScanner(List<String> basePackages);
@SafeVarargs public final Set<Class<?>> scan(Class<? extends Annotation>... annotations);
```

## com.mongoplus.tenant.TenantAspect · mongo-plus-boot

`import com.mongoplus.tenant.TenantAspect;`

声明 `mongo-plus-boot/src/main/java/com/mongoplus/tenant/TenantAspect.java:14`。类型：CLASS；类型参数 `无`；继承或实现 `无显式声明`。

参数类型的原声明import（含Driver值类型，通配符按对应包解析）：

```text
import com.mongoplus.manager.TenantManager;
import org.aspectj.lang.ProceedingJoinPoint;
import org.aspectj.lang.annotation.Around;
import org.aspectj.lang.annotation.Aspect;
import org.springframework.core.annotation.Order;
```

公开声明签名（interface成员隐含public；static/default保留）：

```text
@Around("@annotation(com.mongoplus.annotation.tenant.IgnoreTenant)") public Object ignoreTenant(ProceedingJoinPoint joinPoint) throws Throwable;
```

## com.mongoplus.word.SensitiveWordConfiguration · mongo-plus-boot

`import com.mongoplus.word.SensitiveWordConfiguration;`

声明 `mongo-plus-boot/src/main/java/com/mongoplus/word/SensitiveWordConfiguration.java:16`。类型：CLASS；类型参数 `无`；继承或实现 `无显式声明`。

参数类型的原声明import（含Driver值类型，通配符按对应包解析）：

```text
import com.mongoplus.handler.LoadExtraWord;
import com.mongoplus.manager.SensitiveWordManager;
import com.mongoplus.property.SensitiveWordProperty;
import com.mongoplus.property.SensitiveWordConfigurationProperty;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.lang.Nullable;
```

公开声明签名（interface成员隐含public；static/default保留）：

```text
@Autowired public SensitiveWordConfiguration(SensitiveWordConfigurationProperty wordProperty, @Nullable LoadExtraWord loadExtraWord);
@Deprecated public SensitiveWordConfiguration(WordProperty wordProperty, @Nullable LoadExtraWord loadExtraWord);
@Bean("mongo-plus.sensitive-word-com.mongoplus.word.SensitiveWordConfiguration$WordProperty") @ConditionalOnMissingBean(SensitiveWordConfigurationProperty.class) @ConfigurationProperties(prefix = "mongo-plus.sensitive-word") public static WordProperty wordProperty();
@Bean @ConditionalOnMissingBean(SensitiveWordManager.class) public SensitiveWordManager sensitiveWordManager();
```

## com.mongoplus.word.SensitiveWordConfiguration.WordProperty · mongo-plus-boot

`import com.mongoplus.word.SensitiveWordConfiguration.WordProperty;`

声明 `mongo-plus-boot/src/main/java/com/mongoplus/word/SensitiveWordConfiguration.java:65`。类型：CLASS；类型参数 `无`；继承或实现 `SensitiveWordProperty`。

参数类型的原声明import（含Driver值类型，通配符按对应包解析）：

```text
import com.mongoplus.handler.LoadExtraWord;
import com.mongoplus.manager.SensitiveWordManager;
import com.mongoplus.property.SensitiveWordProperty;
import com.mongoplus.property.SensitiveWordConfigurationProperty;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.lang.Nullable;
```

公开声明签名（interface成员隐含public；static/default保留）：

```text
(无直接声明的公开方法；检查继承接口)
```

## com.mongoplus.annotation.SpelAnnotationHandler · mongo-plus-boot-starter

`import com.mongoplus.annotation.SpelAnnotationHandler;`

声明 `mongo-plus-boot-starter/src/main/java/com/mongoplus/annotation/SpelAnnotationHandler.java:15`。类型：CLASS；类型参数 `无`；继承或实现 `AnnotationHandler`。

参数类型的原声明import（含Driver值类型，通配符按对应包解析）：

```text
import com.mongoplus.handlers.collection.AnnotationHandler;
import org.springframework.context.ApplicationContext;
import org.springframework.core.ParameterNameDiscoverer;
import org.springframework.expression.ExpressionParser;
import java.util.function.Function;
```

公开声明签名（interface成员隐含public；static/default保留）：

```text
public SpelAnnotationHandler(ApplicationContext applicationContext);
@Override public <T, R> R getProperty(T obj, Function<? super T, ? extends R> func);
```

## com.mongoplus.config.MongoPlusAutoConfiguration · mongo-plus-boot-starter

`import com.mongoplus.config.MongoPlusAutoConfiguration;`

声明 `mongo-plus-boot-starter/src/main/java/com/mongoplus/config/MongoPlusAutoConfiguration.java:27`。类型：CLASS；类型参数 `无`；继承或实现 `MongoPlusAutoConfigurationSupport`。

参数类型的原声明import（含Driver值类型，通配符按对应包解析）：

```text
import com.mongoplus.annotation.SpelAnnotationHandler;
import com.mongoplus.cache.global.HandlerCache;
import com.mongoplus.handlers.ReadHandler;
import com.mongoplus.manager.MongoPlusClient;
import com.mongoplus.mapper.BaseMapper;
import com.mongoplus.property.MongoDBCollectionProperty;
import com.mongoplus.property.MongoDBConfigurationProperty;
import com.mongoplus.property.MongoDBFieldProperty;
import com.mongoplus.property.MongoDBLogProperty;
import com.mongoplus.property.MongoLogicDelProperty;
import com.mongoplus.toolkit.CollUtil;
import org.springframework.boot.autoconfigure.domain.EntityScanPackages;
import org.springframework.context.ApplicationContext;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
```

公开声明签名（interface成员隐含public；static/default保留）：

```text
public MongoPlusAutoConfiguration(MongoDBLogProperty mongodbLogProperty, MongoDBCollectionProperty mongodbCollectionProperty, MongoLogicDelProperty mongoLogicDelProperty, MongoDBConfigurationProperty mongoDBConfigurationProperty, BaseMapper baseMapper, MongoDBFieldProperty ignore, ApplicationContext applicationContext, MongoPlusClient mongoPlusClient, SpelAnnotationHandler annotationHandler);
@Override public void init();
public void setReadHandler();
```

## com.mongoplus.config.MongoPlusConfiguration · mongo-plus-boot-starter

`import com.mongoplus.config.MongoPlusConfiguration;`

声明 `mongo-plus-boot-starter/src/main/java/com/mongoplus/config/MongoPlusConfiguration.java:16`。类型：CLASS；类型参数 `无`；继承或实现 `MongoPlusConfigurationSupport`。

参数类型的原声明import（含Driver值类型，通配符按对应包解析）：

```text
import com.mongoplus.annotation.SpelAnnotationHandler;
import com.mongoplus.property.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.ApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
```

公开声明签名（interface成员隐含public；static/default保留）：

```text
public MongoPlusConfiguration(MongoDBConnectProperty mongodbConnectProperty, MongoDBConfigurationProperty mongodbConfigurationProperty, MongoDBLogProperty mongoDBLogProperty);
@Autowired public MongoPlusConfiguration(MongoDBConnectProperty connectProperty, MongoDBConfigurationProperty configurationProperty, MongoDBLogProperty logProperty, MongoDBCollectionProperty collectionProperty, MongoDBFieldProperty fieldProperty, MongoLogicDelProperty logicProperty, MongoEncryptorProperty encryptorProperty, MongoSpringProperty springProperty);
@Bean @ConditionalOnMissingBean public SpelAnnotationHandler spelAnnotationHandler(ApplicationContext applicationContext);
```

## com.mongoplus.config.MongoPropertyConfiguration · mongo-plus-boot-starter

`import com.mongoplus.config.MongoPropertyConfiguration;`

声明 `mongo-plus-boot-starter/src/main/java/com/mongoplus/config/MongoPropertyConfiguration.java:13`。类型：CLASS；类型参数 `无`；继承或实现 `无显式声明`。

参数类型的原声明import（含Driver值类型，通配符按对应包解析）：

```text
import com.mongoplus.property.MongoDBConnectProperty;
import com.mongoplus.toolkit.StringUtils;
import org.springframework.boot.autoconfigure.mongo.MongoProperties;
import java.util.Arrays;
import java.util.stream.Collectors;
```

公开声明签名（interface成员隐含public；static/default保留）：

```text
public MongoPropertyConfiguration(MongoDBConnectProperty mongoDBConnectProperty, MongoProperties mongoProperties);
public void init();
```

## com.mongoplus.config.OverrideMongoConfiguration · mongo-plus-boot-starter

`import com.mongoplus.config.OverrideMongoConfiguration;`

声明 `mongo-plus-boot-starter/src/main/java/com/mongoplus/config/OverrideMongoConfiguration.java:17`。类型：CLASS；类型参数 `无`；继承或实现 `MongoAutoConfiguration`。

参数类型的原声明import（含Driver值类型，通配符按对应包解析）：

```text
import com.mongodb.MongoClientSettings;
import com.mongodb.client.MongoClient;
import com.mongoplus.property.MongoSpringProperty;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.mongo.MongoAutoConfiguration;
import org.springframework.boot.autoconfigure.mongo.MongoClientSettingsBuilderCustomizer;
import org.springframework.lang.NonNull;
import org.springframework.lang.Nullable;
```

公开声明签名（interface成员隐含public；static/default保留）：

```text
public OverrideMongoConfiguration(MongoClient mongoClient, MongoSpringProperty mongoSpringProperty);
@Override public MongoClient mongo(ObjectProvider<MongoClientSettingsBuilderCustomizer> builderCustomizers, MongoClientSettings settings);
```

## com.mongoplus.factory.MongoClientFactoryBean · mongo-plus-boot-starter

`import com.mongoplus.factory.MongoClientFactoryBean;`

声明 `mongo-plus-boot-starter/src/main/java/com/mongoplus/factory/MongoClientFactoryBean.java:9`。类型：CLASS；类型参数 `无`；继承或实现 `FactoryBean<MongoClient>`。

参数类型的原声明import（含Driver值类型，通配符按对应包解析）：

```text
import com.mongodb.client.MongoClient;
import org.springframework.beans.factory.FactoryBean;
```

公开声明签名（interface成员隐含public；static/default保留）：

```text
public MongoClientFactoryBean(MongoClientFactory mongoClientFactory);
@Override public MongoClient getObject() throws Exception;
@Override public Class<?> getObjectType();
```

## com.mongoplus.property.EncryptionPostProcessor · mongo-plus-boot-starter

`import com.mongoplus.property.EncryptionPostProcessor;`

声明 `mongo-plus-boot-starter/src/main/java/com/mongoplus/property/EncryptionPostProcessor.java:12`。类型：CLASS；类型参数 `无`；继承或实现 `EncryptionPostProcessorSupport, EnvironmentPostProcessor`。

参数类型的原声明import（含Driver值类型，通配符按对应包解析）：

```text
import org.springframework.boot.env.EnvironmentPostProcessor;
import org.springframework.boot.SpringApplication;
import org.springframework.core.env.ConfigurableEnvironment;
```

公开声明签名（interface成员隐含public；static/default保留）：

```text
@Override public void postProcessEnvironment(ConfigurableEnvironment environment, SpringApplication application);
```

## com.mongoplus.annotation.SpelAnnotationHandler · mongo-plus-boot4-starter

`import com.mongoplus.annotation.SpelAnnotationHandler;`

声明 `mongo-plus-boot4-starter/src/main/java/com/mongoplus/annotation/SpelAnnotationHandler.java:15`。类型：RECORD；类型参数 `无`；继承或实现 `AnnotationHandler`。

参数类型的原声明import（含Driver值类型，通配符按对应包解析）：

```text
import com.mongoplus.handlers.collection.AnnotationHandler;
import org.springframework.context.ApplicationContext;
import org.springframework.core.ParameterNameDiscoverer;
import org.springframework.expression.ExpressionParser;
import java.util.function.Function;
```

公开声明签名（interface成员隐含public；static/default保留）：

```text
@Override public <T, R> R getProperty(T obj, Function<? super T, ? extends R> func);
```

## com.mongoplus.config.MongoPlusAutoConfiguration · mongo-plus-boot4-starter

`import com.mongoplus.config.MongoPlusAutoConfiguration;`

声明 `mongo-plus-boot4-starter/src/main/java/com/mongoplus/config/MongoPlusAutoConfiguration.java:21`。类型：CLASS；类型参数 `无`；继承或实现 `MongoPlusAutoConfigurationSupport`。

参数类型的原声明import（含Driver值类型，通配符按对应包解析）：

```text
import com.mongoplus.annotation.SpelAnnotationHandler;
import com.mongoplus.manager.MongoPlusClient;
import com.mongoplus.mapper.BaseMapper;
import com.mongoplus.property.MongoDBCollectionProperty;
import com.mongoplus.property.MongoDBConfigurationProperty;
import com.mongoplus.property.MongoDBFieldProperty;
import com.mongoplus.property.MongoDBLogProperty;
import com.mongoplus.property.MongoLogicDelProperty;
import org.springframework.boot.persistence.autoconfigure.EntityScanPackages;
import org.springframework.context.ApplicationContext;
import java.util.List;
```

公开声明签名（interface成员隐含public；static/default保留）：

```text
public MongoPlusAutoConfiguration(MongoDBLogProperty mongodbLogProperty, MongoDBCollectionProperty mongodbCollectionProperty, MongoLogicDelProperty mongoLogicDelProperty, MongoDBConfigurationProperty mongoDBConfigurationProperty, BaseMapper baseMapper, MongoDBFieldProperty ignore, ApplicationContext applicationContext, MongoPlusClient mongoPlusClient, SpelAnnotationHandler annotationHandler);
```

## com.mongoplus.config.MongoPlusConfiguration · mongo-plus-boot4-starter

`import com.mongoplus.config.MongoPlusConfiguration;`

声明 `mongo-plus-boot4-starter/src/main/java/com/mongoplus/config/MongoPlusConfiguration.java:16`。类型：CLASS；类型参数 `无`；继承或实现 `MongoPlusConfigurationSupport`。

参数类型的原声明import（含Driver值类型，通配符按对应包解析）：

```text
import com.mongoplus.annotation.SpelAnnotationHandler;
import com.mongoplus.property.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.ApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
```

公开声明签名（interface成员隐含public；static/default保留）：

```text
public MongoPlusConfiguration(MongoDBConnectProperty mongodbConnectProperty, MongoDBConfigurationProperty mongodbConfigurationProperty, MongoDBLogProperty mongoDBLogProperty);
@Autowired public MongoPlusConfiguration(MongoDBConnectProperty connectProperty, MongoDBConfigurationProperty configurationProperty, MongoDBLogProperty logProperty, MongoDBCollectionProperty collectionProperty, MongoDBFieldProperty fieldProperty, MongoLogicDelProperty logicProperty, MongoEncryptorProperty encryptorProperty, MongoSpringProperty springProperty);
@Bean @ConditionalOnMissingBean public SpelAnnotationHandler spelAnnotationHandler(ApplicationContext applicationContext);
```

## com.mongoplus.config.MongoPropertyConfiguration · mongo-plus-boot4-starter

`import com.mongoplus.config.MongoPropertyConfiguration;`

声明 `mongo-plus-boot4-starter/src/main/java/com/mongoplus/config/MongoPropertyConfiguration.java:14`。类型：CLASS；类型参数 `无`；继承或实现 `无显式声明`。

参数类型的原声明import（含Driver值类型，通配符按对应包解析）：

```text
import com.mongoplus.property.MongoDBConnectProperty;
import com.mongoplus.toolkit.StringUtils;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.mongodb.autoconfigure.MongoProperties;
import org.springframework.context.annotation.Configuration;
import java.util.Arrays;
```

公开声明签名（interface成员隐含public；static/default保留）：

```text
public MongoPropertyConfiguration(MongoDBConnectProperty mongoDBConnectProperty, MongoProperties mongoProperties);
public void init();
```

## com.mongoplus.config.OverrideMongoConfiguration · mongo-plus-boot4-starter

`import com.mongoplus.config.OverrideMongoConfiguration;`

声明 `mongo-plus-boot4-starter/src/main/java/com/mongoplus/config/OverrideMongoConfiguration.java:16`。类型：CLASS；类型参数 `无`；继承或实现 `无显式声明`。

参数类型的原声明import（含Driver值类型，通配符按对应包解析）：

```text
import com.mongodb.client.MongoClient;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
```

公开声明签名（interface成员隐含public；static/default保留）：

```text
@Bean @Primary public MongoClient mongo(MongoClient mongoClient);
```

## com.mongoplus.property.EncryptionPostProcessor · mongo-plus-boot4-starter

`import com.mongoplus.property.EncryptionPostProcessor;`

声明 `mongo-plus-boot4-starter/src/main/java/com/mongoplus/property/EncryptionPostProcessor.java:15`。类型：CLASS；类型参数 `无`；继承或实现 `EncryptionPostProcessorSupport, EnvironmentPostProcessor`。

参数类型的原声明import（含Driver值类型，通配符按对应包解析）：

```text
import com.mongoplus.annotation.comm.NonNull;
import org.springframework.boot.EnvironmentPostProcessor;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.env.OriginTrackedMapPropertySource;
import org.springframework.boot.env.PropertySourceInfo;
import org.springframework.core.env.ConfigurableEnvironment;
```

公开声明签名（interface成员隐含public；static/default保留）：

```text
@Override public void postProcessEnvironment(@NonNull ConfigurableEnvironment environment, @NonNull SpringApplication application);
```

## com.mongoplus.config.MongoPlusAutoConfiguration · mongo-plus-solon-plugin

`import com.mongoplus.config.MongoPlusAutoConfiguration;`

声明 `mongo-plus-solon-plugin/src/main/java/com/mongoplus/config/MongoPlusAutoConfiguration.java:56`。类型：CLASS；类型参数 `无`；继承或实现 `无显式声明`。

参数类型的原声明import（含Driver值类型，通配符按对应包解析）：

```text
import com.mongoplus.annotation.collection.CollectionName;
import com.mongoplus.annotation.collection.TimeSeries;
import com.mongoplus.cache.global.ConversionCache;
import com.mongoplus.cache.global.HandlerCache;
import com.mongoplus.cache.global.ListenerCache;
import com.mongoplus.cache.global.MappingCache;
import com.mongoplus.domain.MongoPlusConvertException;
import com.mongoplus.handlers.CollectionNameHandler;
import com.mongoplus.handlers.IdGenerateHandler;
import com.mongoplus.handlers.MetaObjectHandler;
import com.mongoplus.handlers.TenantHandler;
import com.mongoplus.handlers.collection.AnnotationOperate;
import com.mongoplus.incrementer.IdentifierGenerator;
import com.mongoplus.incrementer.id.AbstractIdGenerateHandler;
import com.mongoplus.incrementer.id.IdWorker;
import com.mongoplus.interceptor.AdvancedInterceptor;
import com.mongoplus.interceptor.AdvancedInterceptorChain;
import com.mongoplus.interceptor.Interceptor;
import com.mongoplus.interceptor.InterceptorChain;
import com.mongoplus.interceptor.business.DynamicCollectionNameInterceptor;
import com.mongoplus.interceptor.business.TenantInterceptor;
import com.mongoplus.listener.Listener;
import com.mongoplus.listener.business.BlockAttackInnerListener;
import com.mongoplus.listener.business.LogListener;
import com.mongoplus.logging.Log;
import com.mongoplus.logging.LogFactory;
import com.mongoplus.manager.MongoPlusClient;
import com.mongoplus.mapper.BaseMapper;
import com.mongoplus.mapper.MongoMapper;
import com.mongoplus.mapper.MongoMapperImpl;
import com.mongoplus.property.MongoDBCollectionProperty;
import com.mongoplus.property.MongoDBConfigurationProperty;
import com.mongoplus.property.MongoDBLogProperty;
import com.mongoplus.property.MongoLogicDelProperty;
import com.mongoplus.scanner.PackageScanner;
import com.mongoplus.strategy.conversion.ConversionStrategy;
import com.mongoplus.strategy.mapping.MappingStrategy;
import com.mongoplus.toolkit.AutoUtil;
import com.mongoplus.toolkit.CollUtil;
import org.noear.solon.Solon;
import org.noear.solon.core.AppContext;
import java.io.IOException;
import java.lang.annotation.Annotation;
import java.lang.reflect.ParameterizedType;
import java.lang.reflect.Type;
import java.util.*;
import java.util.stream.Collectors;
```

公开声明签名（interface成员隐含public；static/default保留）：

```text
public MongoPlusAutoConfiguration(BaseMapper baseMapper, MongoDBLogProperty mongoDBLogProperty, MongoDBCollectionProperty mongoDBCollectionProperty, MongoLogicDelProperty mongoLogicDelProperty, MongoPlusClient mongoPlusClient, MongoDBConfigurationProperty mongoDBConfigurationProperty);
public void init(AppContext context);
public void collectionNameConvert();
public void autoCreateTimeSeries(AppContext context);
public void autoCreateIndexes(AppContext context);
public void setIdGenerateHandler(AppContext context);
```

## com.mongoplus.config.MongoPlusConfiguration · mongo-plus-solon-plugin

`import com.mongoplus.config.MongoPlusConfiguration;`

声明 `mongo-plus-solon-plugin/src/main/java/com/mongoplus/config/MongoPlusConfiguration.java:47`。类型：CLASS；类型参数 `无`；继承或实现 `无显式声明`。

参数类型的原声明import（含Driver值类型，通配符按对应包解析）：

```text
import com.mongodb.client.MongoClient;
import com.mongoplus.cache.codec.MongoPlusCodecCache;
import com.mongoplus.cache.global.DataSourceNameCache;
import com.mongoplus.cache.global.MongoPlusClientCache;
import com.mongoplus.cache.global.SimpleCache;
import com.mongoplus.codecs.MongoPlusCodec;
import com.mongoplus.conn.CollectionManager;
import com.mongoplus.constant.DataSourceConstant;
import com.mongoplus.datasource.MongoDataSourceAspect;
import com.mongoplus.enums.BannerType;
import com.mongoplus.factory.MongoClientFactory;
import com.mongoplus.logic.MongoLogicIgnoreAspect;
import com.mongoplus.manager.DataSourceManager;
import com.mongoplus.manager.MongoPlusClient;
import com.mongoplus.mapper.BaseMapper;
import com.mongoplus.mapper.DefaultBaseMapperImpl;
import com.mongoplus.mapping.MappingMongoConverter;
import com.mongoplus.mapping.MongoConverter;
import com.mongoplus.mapping.SimpleTypeHolder;
import com.mongoplus.meta.MongoPlusBanner;
import com.mongoplus.property.*;
import com.mongoplus.tenant.TenantAspect;
import com.mongoplus.toolkit.CollUtil;
import com.mongoplus.transactional.MongoTransactionalAspect;
import org.noear.solon.Solon;
import org.noear.solon.annotation.Bean;
import org.noear.solon.annotation.Condition;
import org.noear.solon.annotation.Configuration;
import org.noear.solon.annotation.Inject;
import org.noear.solon.core.AppContext;
import org.noear.solon.core.Props;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Optional;
import java.util.stream.Collectors;
import static com.mongoplus.toolkit.MongoUtil.getMongo;
```

公开声明签名（interface成员隐含public；static/default保留）：

```text
public MongoDBFieldProperty mongoDBFieldProperty();
@Bean public MongoDBFieldProperty mongoDBFieldProperty(AppContext context);
@Bean public MongoEncryptorProperty mongoEncryptorProperty();
@Bean @Condition(onMissingBean = MongoClient.class) public MongoClient mongo(MongoClientFactory mongoClientFactory);
@Bean @Condition(onMissingBean = MongoClientFactory.class) public MongoClientFactory mongoClientFactory();
@Bean @Condition(onMissingBean = MongoPlusClient.class) public MongoPlusClient mongoPlusClient(MongoClient mongo, MongoClientFactory mongoClientFactory);
@Bean @Condition(onMissingBean = SimpleTypeHolder.class) public SimpleTypeHolder simpleTypeHolder();
@Bean @Condition(onMissingBean = MongoConverter.class) public MongoConverter mongoConverter();
@Bean("mongoTransactionalAspect") @Condition(onMissingBean = MongoTransactionalAspect.class) public MongoTransactionalAspect mongoTransactionalAspect();
@Bean public MongoPlusAutoConfiguration mongoPlusAutoConfiguration(@Inject BaseMapper baseMapper, @Inject(value = "${mongo-plus.configuration.logic}", required = false) MongoLogicDelProperty mongoLogicDelProperty, MongoPlusClient mongoPlusClient);
@Bean @Condition(onMissingBean = BaseMapper.class) public BaseMapper baseMapper(MongoPlusClient mongoPlusClient, MongoConverter mongoConverter);
@Bean @Condition(onMissingBean = DataSourceManager.class) public DataSourceManager dataSourceManager(MongoPlusClient mongoPlusClient, MongoClientFactory mongoClientFactory);
@Bean("mongoDataSourceAspect") @Condition(onMissingBean = MongoDataSourceAspect.class) public MongoDataSourceAspect mongoDataSourceAspect();
@Bean("mongoLogicIgnoreAspect") @Condition(onMissingBean = MongoLogicIgnoreAspect.class) public MongoLogicIgnoreAspect mongoLogicIgnoreAspect();
@Bean("tenantAspect") @Condition(onMissingBean = TenantAspect.class) public TenantAspect tenantAspect();
```

## com.mongoplus.config.XPluginAuto · mongo-plus-solon-plugin

`import com.mongoplus.config.XPluginAuto;`

声明 `mongo-plus-solon-plugin/src/main/java/com/mongoplus/config/XPluginAuto.java:23`。类型：CLASS；类型参数 `无`；继承或实现 `Plugin`。

参数类型的原声明import（含Driver值类型，通配符按对应包解析）：

```text
import com.mongoplus.annotation.mapper.Mongo;
import com.mongoplus.annotation.transactional.MongoTransactional;
import com.mongoplus.datasource.MongoDataSourceAspect;
import com.mongoplus.logic.MongoLogicIgnoreAspect;
import com.mongoplus.mapper.BaseMapper;
import com.mongoplus.mapper.MongoMapper;
import com.mongoplus.proxy.MapperProxy;
import com.mongoplus.scanner.meta.MetadataReader;
import com.mongoplus.scanner.meta.MetadataReaderFactory;
import com.mongoplus.tenant.TenantAspect;
import com.mongoplus.transactional.MongoTransactionalAspect;
import org.noear.solon.annotation.Inject;
import org.noear.solon.core.AppContext;
import org.noear.solon.core.BeanInjector;
import org.noear.solon.core.Plugin;
```

公开声明签名（interface成员隐含public；static/default保留）：

```text
@Override public void start(AppContext context);
```

## com.mongoplus.datasource.MongoDataSourceAspect · mongo-plus-solon-plugin

`import com.mongoplus.datasource.MongoDataSourceAspect;`

声明 `mongo-plus-solon-plugin/src/main/java/com/mongoplus/datasource/MongoDataSourceAspect.java:15`。类型：CLASS；类型参数 `无`；继承或实现 `Interceptor`。

参数类型的原声明import（含Driver值类型，通配符按对应包解析）：

```text
import com.mongoplus.annotation.datasource.MongoDs;
import com.mongoplus.cache.global.DataSourceNameCache;
import com.mongoplus.domain.MongoPlusException;
import com.mongoplus.toolkit.StringUtils;
import org.noear.solon.core.aspect.Interceptor;
import org.noear.solon.core.aspect.Invocation;
import java.util.Optional;
```

公开声明签名（interface成员隐含public；static/default保留）：

```text
@Override public Object doIntercept(Invocation inv) throws Throwable;
```

## com.mongoplus.logic.MongoLogicIgnoreAspect · mongo-plus-solon-plugin

`import com.mongoplus.logic.MongoLogicIgnoreAspect;`

声明 `mongo-plus-solon-plugin/src/main/java/com/mongoplus/logic/MongoLogicIgnoreAspect.java:15`。类型：CLASS；类型参数 `无`；继承或实现 `Interceptor`。

参数类型的原声明import（含Driver值类型，通配符按对应包解析）：

```text
import com.mongoplus.annotation.logice.IgnoreLogic;
import com.mongoplus.manager.LogicManager;
import org.noear.solon.core.aspect.Interceptor;
import org.noear.solon.core.aspect.Invocation;
import java.util.Optional;
```

公开声明签名（interface成员隐含public；static/default保留）：

```text
@Override public Object doIntercept(Invocation inv) throws Throwable;
```

## com.mongoplus.scanner.CollectionScanner · mongo-plus-solon-plugin

`import com.mongoplus.scanner.CollectionScanner;`

声明 `mongo-plus-solon-plugin/src/main/java/com/mongoplus/scanner/CollectionScanner.java:8`。类型：CLASS；类型参数 `无`；继承或实现 `无显式声明`。

参数类型的原声明import（含Driver值类型，通配符按对应包解析）：

```text
import java.lang.annotation.Annotation;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArraySet;
```

公开声明签名（interface成员隐含public；static/default保留）：

```text
public static void addCollectionClass(Class<? extends Annotation> annotationClazz, Class<?> clazz);
public static Set<Class<?>> getClasses(Class<? extends Annotation> annotationClazz);
public static boolean contains(Class<? extends Annotation> annotationClazz, Class<?> clazz);
public static Map<Class<? extends Annotation>, Set<Class<?>>> getAll();
public static void clear();
```

## com.mongoplus.tenant.TenantAspect · mongo-plus-solon-plugin

`import com.mongoplus.tenant.TenantAspect;`

声明 `mongo-plus-solon-plugin/src/main/java/com/mongoplus/tenant/TenantAspect.java:15`。类型：CLASS；类型参数 `无`；继承或实现 `Interceptor`。

参数类型的原声明import（含Driver值类型，通配符按对应包解析）：

```text
import com.mongoplus.annotation.tenant.IgnoreTenant;
import com.mongoplus.manager.TenantManager;
import org.noear.solon.core.aspect.Interceptor;
import org.noear.solon.core.aspect.Invocation;
import java.util.Optional;
```

公开声明签名（interface成员隐含public；static/default保留）：

```text
@Override public Object doIntercept(Invocation inv) throws Throwable;
```
