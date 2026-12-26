package com.mongoplus.reactive.autoconfigure;

import com.mongoplus.reactive.ReactiveMongoPlus;
import com.mongoplus.reactive.annotation.ReactiveMongoMapperScan;
import com.mongoplus.reactive.mapper.ReactiveMongoMapper;
import org.springframework.beans.factory.FactoryBean;
import org.springframework.beans.factory.ListableBeanFactory;
import org.springframework.beans.factory.annotation.AnnotatedBeanDefinition;
import org.springframework.beans.factory.config.BeanDefinition;
import org.springframework.beans.factory.config.RuntimeBeanReference;
import org.springframework.beans.factory.support.BeanDefinitionBuilder;
import org.springframework.beans.factory.support.BeanDefinitionRegistry;
import org.springframework.context.annotation.ClassPathScanningCandidateComponentProvider;
import org.springframework.context.annotation.FullyQualifiedAnnotationBeanNameGenerator;
import org.springframework.context.annotation.ImportBeanDefinitionRegistrar;
import org.springframework.core.env.Environment;
import org.springframework.core.io.ResourceLoader;
import org.springframework.core.type.AnnotationMetadata;
import org.springframework.core.type.filter.AssignableTypeFilter;
import org.springframework.util.Assert;
import org.springframework.util.ClassUtils;

import java.util.LinkedHashSet;
import java.util.Set;

/**
 * 仅发现响应式 Mapper 接口。代理由当前容器中的 {@link ReactiveMongoPlus} 创建。
 */
public final class ReactiveMongoMapperRegistrar implements ImportBeanDefinitionRegistrar {

    private final Environment environment;
    private final ResourceLoader resourceLoader;

    public ReactiveMongoMapperRegistrar(Environment environment, ResourceLoader resourceLoader) {
        this.environment = environment;
        this.resourceLoader = resourceLoader;
    }

    @Override
    public void registerBeanDefinitions(AnnotationMetadata metadata, BeanDefinitionRegistry registry) {
        if (!environment.getProperty(ReactiveMongoPlusProperties.PREFIX + ".enabled", Boolean.class, true)) {
            return;
        }
        ReactiveMongoMapperScan scan = metadata.getAnnotations().get(ReactiveMongoMapperScan.class).synthesize();
        Set<String> packages = new LinkedHashSet<>();
        for (String basePackage : scan.basePackages()) {
            packages.add(environment.resolveRequiredPlaceholders(basePackage).trim());
        }
        for (Class<?> marker : scan.basePackageClasses()) {
            packages.add(ClassUtils.getPackageName(marker));
        }
        if (packages.isEmpty()) {
            packages.add(ClassUtils.getPackageName(metadata.getClassName()));
        }
        ClassPathScanningCandidateComponentProvider scanner =
                new ClassPathScanningCandidateComponentProvider(false, environment) {
                    @Override
                    protected boolean isCandidateComponent(AnnotatedBeanDefinition definition) {
                        AnnotationMetadata candidate = definition.getMetadata();
                        return candidate.isIndependent() && candidate.isInterface() && !candidate.isAnnotation();
                    }
                };
        scanner.setResourceLoader(resourceLoader);
        scanner.addIncludeFilter(new AssignableTypeFilter(ReactiveMongoMapper.class));
        for (String basePackage : packages) {
            Assert.hasText(basePackage, "响应式 Mapper 扫描包名不能为空");
            for (BeanDefinition candidate : scanner.findCandidateComponents(basePackage)) {
                registerMapper(registry, candidate);
            }
        }
    }

    private void registerMapper(BeanDefinitionRegistry registry, BeanDefinition candidate) {
        Class<?> type = ClassUtils.resolveClassName(candidate.getBeanClassName(), resourceLoader.getClassLoader());
        // 跳过未绑定实体的泛型基接口、显式声明的 Bean 和重复扫描到的接口。
        if (type.getTypeParameters().length != 0 || registry instanceof ListableBeanFactory factory
                && factory.getBeanNamesForType(type, true, false).length != 0) {
            return;
        }
        String name = FullyQualifiedAnnotationBeanNameGenerator.INSTANCE.generateBeanName(candidate, registry);
        Assert.state(!registry.isBeanNameInUse(name), () -> "响应式 Mapper Bean 名称冲突 " + name + "，接口 " + type.getName());
        BeanDefinition definition = BeanDefinitionBuilder.rootBeanDefinition(MapperFactoryBean.class)
                .addConstructorArgValue(type)
                .addConstructorArgValue(new RuntimeBeanReference(ReactiveMongoPlus.class))
                .getBeanDefinition();
        definition.setAttribute(FactoryBean.OBJECT_TYPE_ATTRIBUTE, type);
        registry.registerBeanDefinition(name, definition);
    }

    static final class MapperFactoryBean<M extends ReactiveMongoMapper<?>> implements FactoryBean<M> {

        private final Class<M> mapperType;
        private final ReactiveMongoPlus mongoPlus;

        MapperFactoryBean(Class<M> mapperType, ReactiveMongoPlus mongoPlus) {
            this.mapperType = mapperType;
            this.mongoPlus = mongoPlus;
        }

        @Override
        public M getObject() {
            return mongoPlus.getMapper(mapperType);
        }

        @Override
        public Class<?> getObjectType() {
            return mapperType;
        }
    }
}
