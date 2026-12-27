package com.mongoplus.regression;

import com.mongodb.BasicDBObject;
import com.mongoplus.conditions.*;
import com.mongoplus.conditions.interfaces.BaseCondition;
import com.mongoplus.conditions.interfaces.query.BaseQueryCondition;
import com.mongoplus.conditions.interfaces.query.condition.ConditionMetaObject;
import com.mongoplus.conditions.interfaces.update.BaseUpdateCondition;
import com.mongoplus.conditions.query.QueryWrapper;
import com.mongoplus.conditions.update.UpdateWrapper;
import com.mongoplus.handlers.condition.*;
import com.mongoplus.model.Order;
import com.mongoplus.model.Projection;
import com.mongoplus.support.SFunction;
import org.bson.Document;
import org.junit.jupiter.api.*;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

class StateLiveIT extends Mutation {
    @TestFactory List<DynamicTest> reuse() {
        List<DynamicTest> tests = new ArrayList<>();
        for (var method:methods(BaseQueryCondition.class,"addCondition")) {
            tests.add(test(key(method),method,()->{
                prepare(data());
                var q=new QueryWrapper<Row>();
                var match=q.getBaseCondition("gte",Row::getScore,2);
                var order=new Order("score",-1);
                var fields=List.of(Projection.display(Row::getScore));
                var t=method.getParameterTypes()[0];
                if (t!=ConditionMetaObject.class) q.addConditionMetaObject(match);
                if (t!=Order.class) q.addOrder(order);
                if (t!=List.class) q.addProjection(fields);
                Object part=t==Order.class?order:t==List.class?fields:match;
                assertSame(q,invoke(method,q,List.of(part)));
                assertSame(q,q.getTypedThis());
                assertSame(q,q.typeThis());
                assertEquals(List.of(match),q.getConditionMetaObjects());
                assertEquals(List.of(order),q.getOrderList());
                assertEquals(fields,q.getProjectionList());
                var before=q.getConditionModel();
                var expected=raw.find(Document.parse("{score:{$gte:2}}")).sort(new Document("score",-1))
                        .projection(new Document("score",1)).into(new ArrayList<>());
                assertTrue(q.isNotEmpty());
                assertTrue(q.isNotEmpty(BuildCondition.condition()));
                var result=mapper.list(q,Document.class);
                assertEquals(expected,result);
                var cmd=commands.get(1);
                assertEquals(name,cmd.get("find"));
                assertEquals(q.buildCondition().getCondition().toBsonDocument(),cmd.get("filter",Document.class).toBsonDocument());
                assertEquals(q.buildCondition(BuildCondition.condition()).getSort().get("score"),-1);
                q.clear();
                assertNotSame(before,q.getConditionModel());
                assertFalse(q.isNotEmpty());
                assertEquals(data(),mapper.list(q,Document.class));
                for (String op:List.of("getOrderList","getProjectionList","getConditionMetaObjects","getConditionModel",
                        "buildCondition","isNotEmpty","clear")) cover(api(Wrapper.class,op));
                cover(api(BaseQueryCondition.class,"getBaseCondition",String.class,SFunction.class,Object.class));
                cover(api(BaseCondition.class,"typeThis"));
                cover(api(AbstractChainWrapper.class,"getTypedThis"));
                cover(api(Wrapper.class,"buildCondition",Condition.class));
                cover(api(q.getClass(),"buildCondition",Condition.class));
                cover(api(Wrapper.class,"isNotEmpty",Condition.class));
                cover(api(q.getClass(),"isNotEmpty",Condition.class));
                if (t!=ConditionMetaObject.class) cover(api(Wrapper.class,"addConditionMetaObject",ConditionMetaObject.class));
                if (t!=Order.class) cover(api(Wrapper.class,"addOrder",Order.class));
                if (t!=List.class) cover(api(Wrapper.class,"addProjection",List.class));
            }));
        }
        for (var m:methods(Wrapper.class,"addBasicDBObject")) {
            tests.add(test(key(m),m,()->{
                prepare(data());
                var q=new QueryWrapper<Row>();
                var filter=new BasicDBObject("score",2);
                Object input=m.getParameterTypes()[0]==List.class?List.of(filter):filter;
                invoke(m,q,List.of(input));
                assertEquals(List.of(filter),q.getBasicDBObjectList());
                var result=mapper.list(q,Document.class);
                assertEquals(new Document("score",2),wire("find").get("filter"));
                assertEquals(raw.find(new Document("score",2)).into(new ArrayList<>()),result);
                cover(api(Wrapper.class,"getBasicDBObjectList"));
            }));
        }
        var add=api(BaseUpdateCondition.class,"addUpdateCondition",ConditionMetaObject.class);
        tests.add(test("reuseUpdate",add,()->{
            prepare(data());
            var u=new UpdateWrapper<Row>().eq("_id","r1").set(Row::getScore,12)
                    .updateCustom(Document.parse("{$unset:{tag:1}}"));
            assertFalse(u.getUpdateBson().isEmpty());
            u.clear();
            assertTrue(u.getUpdateBson().isEmpty());
            assertTrue(u.getUpdateCompareList().isEmpty());
            u.eq("_id","r2");
            var increment=new UpdateWrapper<Row>().inc(Row::getScore,2).getUpdateCompareList().get(0);
            invoke(add,u,List.of(increment));
            var first=u.buildUpdateCondition();
            var second=u.buildUpdateCondition(BuildCondition.condition());
            assertEquals(first.getRight(),second.getRight());
            assertEquals(first.getLeft(),u.buildCondition(BuildCondition.condition()).getCondition());
            assertTrue(mapper.update(u));
            var sent=wire("update").getList("updates",Document.class).get(0);
            assertEquals(Document.parse("{$inc:{score:2}}"),sent.get("u"));
            control.updateOne(new Document("_id","r2"),Document.parse("{$inc:{score:2}}"));
            compare();
            for (String op:List.of("clear","getUpdateBson","getUpdateCompareList","buildUpdateCondition"))
                cover(api(u.getClass(),op));
            cover(api(u.getClass(),"buildUpdateCondition",Condition.class));
            cover(api(u.getClass(),"buildCondition",Condition.class));
        }));
        return tests;
    }
}
