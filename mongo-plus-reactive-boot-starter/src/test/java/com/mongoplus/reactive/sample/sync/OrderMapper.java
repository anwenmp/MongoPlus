package com.mongoplus.reactive.sample.sync;

import com.mongoplus.mapper.MongoMapper;
import com.mongoplus.reactive.autoconfigure.ReactiveMongoPlusAutoConfigurationTest.Order;

/** 故意与另一个包下的响应式 Mapper 同名。 */
public interface OrderMapper extends MongoMapper<Order> {
}
