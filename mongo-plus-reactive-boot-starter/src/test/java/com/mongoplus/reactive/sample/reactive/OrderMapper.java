package com.mongoplus.reactive.sample.reactive;

import com.mongoplus.reactive.autoconfigure.ReactiveMongoPlusAutoConfigurationTest.Order;
import com.mongoplus.reactive.mapper.ReactiveMongoMapper;

/** 故意与另一个包下的同步 Mapper 同名。 */
public interface OrderMapper extends ReactiveMongoMapper<Order> {
}
