package com.mongoplus.reactive.annotation;

import com.mongoplus.reactive.autoconfigure.ReactiveMongoMapperRegistrar;
import com.mongoplus.reactive.mapper.ReactiveMongoMapper;
import org.springframework.context.annotation.Import;
import org.springframework.core.annotation.AliasFor;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * 将指定包中绑定了实体的 {@link ReactiveMongoMapper} 子接口注册为 Spring Bean。
 * 未指定扫描范围时，使用配置类所在的包及其子包。
 * Bean 名默认为接口全限定名，避免和其他包中的同名同步 Mapper 冲突。
 */
@Target(ElementType.TYPE)
@Retention(RetentionPolicy.RUNTIME)
@Documented
@Import(ReactiveMongoMapperRegistrar.class)
public @interface ReactiveMongoMapperScan {

    /** 扫描包名，与 {@link #basePackages()} 等价。 */
    @AliasFor("basePackages")
    String[] value() default {};

    /** 扫描包名，支持配置占位符。 */
    @AliasFor("value")
    String[] basePackages() default {};

    /** 用标记类的包指定扫描范围。 */
    Class<?>[] basePackageClasses() default {};
}
