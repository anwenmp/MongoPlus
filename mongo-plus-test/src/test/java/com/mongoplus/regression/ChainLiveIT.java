package com.mongoplus.regression;

import com.mongodb.client.model.*;
import com.mongoplus.aggregate.*;
import com.mongoplus.conditions.query.*;
import com.mongoplus.conditions.update.*;
import com.mongoplus.mapping.TypeReference;
import com.mongoplus.model.*;
import com.mongoplus.repository.IRepository;
import com.mongoplus.service.impl.ServiceImpl;
import com.mongoplus.support.SFunction;
import com.mongoplus.toolkit.Wrappers;
import org.bson.Document;
import org.junit.jupiter.api.*;
import java.lang.reflect.Method;
import java.util.*;
import java.util.function.Consumer;
import static org.junit.jupiter.api.Assertions.*;

class ChainLiveIT extends Mutation {
    final ServiceImpl<Row> service = new ServiceImpl<>();

    @TestFactory List<DynamicTest> chains() {
        service.setBaseMapper(base);
        service.setClazz(Row.class);
        List<DynamicTest> tests = new ArrayList<>();
        for (var api : List.of(ChainQuery.class,ChainUpdate.class,ChainAggregate.class)) {
            for (var m : api.getDeclaredMethods()) {
                if (m.isSynthetic()) continue;
                tests.add(test(key(m),m,()->run(m)));
            }
        }
        for (var m : methods(Wrappers.class,"lambdaQuery lambdaUpdate lambdaAggregate"))
            tests.add(test(key(m),m,()->factory(m)));
        for (var m:methods(com.mongoplus.toolkit.ChainWrappers.class,
                "lambdaQueryChain lambdaUpdateChain lambdaAggregatesChain"))
            tests.add(test(key(m),m,()->factory(m)));
        tests.add(test("repositoryCollection",api(IRepository.class,"getCollection",String.class),()->{
            prepare(data());
            var c = service.getCollection(db.getName());
            assertEquals(raw.getNamespace(),c.getNamespace());
            assertEquals(service.list(Document.class),c.find().into(new ArrayList<>()));
            wire("find");
            cover(api(com.mongoplus.repository.impl.RepositoryImpl.class,"getCollection",String.class));
        }));
        tests.add(test("lambdaUpdate",api(UpdateWrapper.class,"lambdaUpdate"),()->{
            prepare(data());
            var update = new UpdateWrapper<Row>().lambdaUpdate().eq(Row::getScore,2);
            com.mongoplus.conditions.interfaces.update.UpdateCondition<Row,?> operation = update;
            operation.updateCustom(Document.parse("{$inc:{score:3}}"));
            assertTrue(mapper.update(update));
            wire("update");
            control.updateOne(new Document("score",2),Document.parse("{$inc:{score:3}}"));
            compare();
            cover(api(com.mongoplus.conditions.interfaces.update.UpdateCondition.class,"updateCustom",
                    org.bson.conversions.Bson.class));
        }));
        return tests;
    }

    void factory(Method m) throws Throwable {
        prepare(data());
        Object wrapper = invoke(m,null,switch (m.getParameterCount()) {
            case 0 -> List.of();
            case 1 -> List.of(Row.class);
            default -> List.of(base,Row.class);
        });
        if (wrapper instanceof LambdaQueryChainWrapper<?> chain) {
            var rows = ((LambdaQueryChainWrapper<Row>)chain).eq(Row::getScore,2).list(Document.class);
            wire("find");
            assertEquals(raw.find(new Document("score",2)).into(new ArrayList<>()),rows);
        } else if (wrapper instanceof LambdaUpdateChainWrapper<?> chain) {
            assertTrue(((LambdaUpdateChainWrapper<Row>)chain).eq(Row::getScore,2).inc(Row::getScore,3).update());
            wire("update");
            control.updateOne(new Document("score",2),Document.parse("{$inc:{score:3}}"));
            compare();
        } else if (wrapper instanceof LambdaAggregateChainWrapper<?> chain) {
            var rows = chain.limit(2).list(Document.class);
            assertEquals(List.of(new Document("$limit",2)),wire("aggregate").get("pipeline"));
            assertEquals(raw.aggregate(List.of(new Document("$limit",2))).into(new ArrayList<>()),rows);
        } else if (wrapper instanceof QueryWrapper<?> query) {
            var result = mapper.list(((QueryWrapper<Row>)query).eq(Row::getScore,2),Document.class);
            wire("find");
            assertEquals(raw.find(new Document("score",2)).into(new ArrayList<>()),result);
        } else if (wrapper instanceof UpdateWrapper<?> update) {
            base.update(update.eq("score",2).updateCustom(Document.parse("{$inc:{score:3}}")),Row.class);
            wire("update");
            cover(api(UpdateChainWrapper.class,"updateCustom",org.bson.conversions.Bson.class));
            control.updateOne(new Document("score",2),Document.parse("{$inc:{score:3}}"));
            compare();
        } else {
            var result = mapper.list(((AggregateWrapper)wrapper).limit(2),Document.class);
            assertEquals(List.of(new Document("$limit",2)),wire("aggregate").get("pipeline"));
            assertEquals(raw.aggregate(List.of(new Document("$limit",2))).into(new ArrayList<>()),result);
        }
    }

    void run(Method method) throws Throwable {
        prepare(data());
        var owner = method.getDeclaringClass();
        var op = method.getName();
        boolean page = op.equals("page");
        boolean distinct = op.equals("distinct");
        boolean agg = owner==ChainAggregate.class;
        boolean update = owner==ChainUpdate.class;
        String factory = update?"lambdaUpdate":agg?(op.equals("one")?"lambdaAggregate":"lambdaAggregates"):"lambdaQuery";
        Object chain = invoke(api(IRepository.class,factory),service,List.of());
        Document filter = new Document("score",2);
        if (update) {
            var u = (LambdaUpdateChainWrapper<Row>)chain;
            u.eq(Row::getScore,2);
            if (op.startsWith("update")) u.inc(Row::getScore,5);
        } else if (agg) ((LambdaAggregateChainWrapper<Row>)chain).match(filter);
        else {
            var q = (LambdaQueryChainWrapper<Row>)chain;
            if (page) q.orderByDesc(Row::getScore);
            else q.eq(Row::getScore,2);
        }
        List<Object> args = new ArrayList<>();
        var numbers = Arrays.asList(method.getParameterTypes()).contains(PageParam.class)
                ? List.of(5).iterator():List.of(2,2,5).iterator();
        for (var t : method.getParameterTypes()) {
            if (t==Class.class) args.add(distinct?String.class:Document.class);
            else if (t==String.class) args.add("tag");
            else if (t==SFunction.class) args.add((SFunction<Row,Object>)Row::getTag);
            else if (t==TypeReference.class) args.add(new TypeReference<String>(){});
            else if (t==Object.class) args.add(CrudLiveIT.row("r2",20));
            else if (t==Integer.class) args.add(numbers.next());
            else if (t==PageParam.class) args.add(new PageParam(2,2));
            else if (t==Consumer.class) args.add((Consumer<FindOneAndDeleteOptions>)o->o.sort(new Document("score",1)));
            else args.add(t.getConstructor().newInstance());
        }
        Object value = invoke(method,chain,args);
        if (update) {
            assertEquals(true,value);
            if (op.startsWith("update")) {
                wire("update");
                control.updateOne(filter,Document.parse("{$inc:{score:5}}"));
            } else {
                wire("delete");
                control.deleteOne(filter);
            }
            compare();
        } else if (op.startsWith("findOne")) {
            wire("findAndModify");
            assertEquals(data().get(1),ReadLiveIT.document(value));
            if (op.endsWith("Remove")) control.deleteOne(filter);
            else control.replaceOne(filter,ReadLiveIT.document(CrudLiveIT.row("r2",20)));
            compare();
        } else if (page) {
            var result = (PageResult<?>)value;
            wire("find");
            assertEquals(4,result.getTotalSize());
            assertEquals(raw.find().sort(new Document("score",-1)).skip(2).limit(2).into(new ArrayList<>()),
                    result.getContentData().stream().map(ReadLiveIT::document).toList());
        } else if (distinct) {
            wire("distinct");
            assertEquals(raw.distinct("tag",filter,String.class).into(new ArrayList<>()),value);
        } else if (op.equals("count")) {
            assertFalse(success.isEmpty());
            assertEquals(raw.countDocuments(filter),value);
        } else {
            var pipeline = List.of(new Document("$match",filter));
            if (agg) assertEquals(pipeline,wire("aggregate").get("pipeline")); else wire("find");
            var expected = agg?raw.aggregate(pipeline).into(new ArrayList<>()):raw.find(filter).into(new ArrayList<>());
            var result = op.equals("one") ? List.of(value) : (List<?>)value;
            assertEquals(expected,result.stream().map(ReadLiveIT::document).toList());
        }
    }
}
