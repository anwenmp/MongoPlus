package com.mongoplus.regression;

import com.mongodb.BasicDBObject;
import com.mongodb.client.model.Filters;
import com.mongodb.client.model.Updates;
import com.mongoplus.bson.MongoPlusBasicDBObject;
import com.mongoplus.conditions.AbstractChainWrapper;
import com.mongoplus.conditions.Wrapper;
import com.mongoplus.conditions.interfaces.query.condition.ConditionMetaObject;
import com.mongoplus.conditions.query.QueryWrapper;
import com.mongoplus.conditions.update.UpdateChainWrapper;
import com.mongoplus.conditions.update.UpdateWrapper;
import com.mongoplus.enums.*;
import com.mongoplus.handlers.condition.*;
import com.mongoplus.model.BuildUpdate;
import com.mongoplus.model.Projection;
import org.bson.Document;
import org.bson.conversions.Bson;
import org.junit.jupiter.api.*;
import java.util.*;
import java.util.function.*;
import static org.junit.jupiter.api.Assertions.*;

class MappingExtraConditionLiveIT extends Mutation {
    @TestFactory List<DynamicTest> builders(){
        var tests=new ArrayList<DynamicTest>();
        for (var op:List.of("Update","AddToSet","CurrentDate","Rename","Pull","Unset","Push")) {
            var method=api(UpdateCondition.class,"build"+op+"Condition",List.class,BuildUpdate.class);
            tests.add(test(key(method),method,()->{
                prepare(data());
                var u=new UpdateWrapper<Row>().eq("_id","r2");
                var expected=switch(op) {
                    case "Update" -> {u.inc("score",8);yield Document.parse("{$inc:{score:8}}");}
                    case "AddToSet" -> {u.addToSet("nums",List.of(7));yield Document.parse("{$addToSet:{nums:{$each:[7]}}}");}
                    case "CurrentDate" -> {u.currentDate("changed",CurrentDateType.DATE);yield Document.parse("{$currentDate:{changed:{$type:'date'}}}");}
                    case "Rename" -> {u.rename("score","changed");yield Document.parse("{$rename:{score:'changed'}}");}
                    case "Pull" -> {u.pull("nums",2);yield Document.parse("{$pull:{nums:2}}");}
                    case "Unset" -> {u.unset("score");yield Document.parse("{$unset:{score:''}}");}
                    case "Push" -> {u.push("nums",6);yield Document.parse("{$push:{nums:6}}");}
                    default -> throw new AssertionError(op);
                };
                var list=u.getUpdateCompareList();
                var first=list.get(0);
                var builder=new BuildCondition();
                var part=(BasicDBObject)invoke(method,builder,List.of(list,new BuildUpdate(first,new BasicDBObject())));
                var opEnum=Arrays.stream(UpdateConditionEnum.values()).filter(e->e.getSubCondition().equals(first.getCondition())).findFirst().orElseThrow();
                assertEquals(part,builder.updateValue(opEnum,list));
                var pair=builder.updateCondition(u);
                var key=expected.keySet().iterator().next();
                assertEquals(expected.toBsonDocument(),new Document(key,part).toBsonDocument());
                assertEquals(expected.toBsonDocument(),pair.getRight().toBsonDocument());
                assertTrue(mapper.update(u));
                assertEquals(expected,wire("update").getList("updates",Document.class).get(0).get("u"));
                control.updateOne(new Document("_id","r2"),expected);
                if (op.equals("CurrentDate")) {
                    var actual=raw.find().sort(new Document("_id",1)).into(new ArrayList<>());
                    var nativeRows=control.find().sort(new Document("_id",1)).into(new ArrayList<>());
                    Date t1=(Date)actual.get(1).remove("changed"),t2=(Date)nativeRows.get(1).remove("changed");
                    assertTrue(Math.abs(t1.getTime()-t2.getTime())<10000);
                    assertEquals(nativeRows,actual);
                } else compare();
                cover(api(AbstractCondition.class,"updateValue",UpdateConditionEnum.class,List.class));
                cover(api(AbstractCondition.class,"updateCondition",UpdateChainWrapper.class));
                cover(api(Condition.class,"updateCondition",UpdateChainWrapper.class));
            }));
        }
        for (var method:methods(BuildCondition.class,"simpleUpdateLogic")) {
            tests.add(test(key(method),method,()->{
                prepare(data());
                var builder=new BuildCondition();
                var part=new UpdateWrapper<Row>().set("score",6).getUpdateCompareList().get(0);
                var list=new ArrayList<Bson>();
                boolean set=method.getParameterTypes()[2]==BiFunction.class;
                Object fn=set?(BiFunction<String,Object,Bson>) Updates::set:(Function<String,Bson>) Updates::unset;
                invoke(method,builder,List.of(list,part,fn));
                assertEquals(1,list.size());
                var filter=new Document("_id","r3");
                var nativeUpdate=set?Document.parse("{$set:{score:6}}"):Document.parse("{$unset:{score:''}}");
                var write=base.getExecute().executeUpdateOne(new com.mongoplus.model.MutablePair<>(filter,list.get(0)),null,raw);
                assertEquals(1,write.getModifiedCount());
                assertEquals(nativeUpdate,wire("update").getList("updates",Document.class).get(0).get("u"));
                control.updateOne(filter,nativeUpdate);
                compare();
            }));
        }
        tests.add(test("query",api(BuildCondition.class,"condition"),()->{
            prepare(data());
            var previous=BuildCondition.condition();
            var builder=new BuildCondition();
            try {
                BuildCondition.setCondition(builder);
                assertSame(builder,BuildCondition.condition());
                var q=new QueryWrapper<Row>();
                assertTrue(builder.isEmpty(q));
                q.eq(Row::getScore,2);
                assertTrue(builder.isNotEmpty(q));
                var expected=Document.parse("{score:{$eq:2}}");
                var item=q.getConditionMetaObjects().get(0);
                var f=builder.queryCondition(item,new MongoPlusBasicDBObject());
                var fields=builder.projectionCondition(List.of(Projection.display(Row::getScore)));
                assertEquals(new BasicDBObject("score",1),fields);
                assertEquals(expected.toBsonDocument(),f.toBsonDocument());
                assertEquals(f,builder.queryCondition(q).getCondition());
                assertEquals(f,builder.queryCondition(q.getConditionMetaObjects()));
                assertEquals(f,builder.queryCondition(item));
                var rows=base.getExecute().executeQuery(f,fields,null,Document.class,raw).into(new ArrayList<>());
                assertEquals(expected,wire("find").get("filter"));
                assertEquals(raw.find(expected).projection(fields).into(new ArrayList<>()),rows);
                var or=new MongoPlusBasicDBObject();
                q.eq(Row::getTag,"red");
                builder.logic(q,or,Filters::or);
                var expectedOr=Document.parse("{$or:[{score:{$eq:2}},{tag:{$eq:'red'}}]}");
                assertEquals(expectedOr.toBsonDocument(),or.toBsonDocument());
                assertEquals(raw.find(expectedOr).into(new ArrayList<>()),mapper.list(new QueryWrapper<Row>().custom(or),Document.class));
                cover(api(BuildCondition.class,"logic",Wrapper.class,MongoPlusBasicDBObject.class,Function.class));
                cover(api(BuildCondition.class,"setCondition",Condition.class));
                for (var t:List.of(Condition.class,AbstractCondition.class)) {
                    cover(api(t,"queryCondition",ConditionMetaObject.class));
                    cover(api(t,"queryCondition",List.class));
                }
                for (var t:List.of(BuildCondition.class,AbstractCondition.class))
                    cover(api(t,"queryCondition",ConditionMetaObject.class,MongoPlusBasicDBObject.class));
                for (var t:List.of(BuildCondition.class,Condition.class))
                    cover(api(t,"queryCondition",Wrapper.class));
                cover(api(Condition.class,"projectionCondition",List.class));
                cover(api(Condition.class,"isEmpty",AbstractChainWrapper.class));
                cover(api(Condition.class,"isNotEmpty",AbstractChainWrapper.class));
            } finally { BuildCondition.setCondition(previous); }
        }));
        return tests;
    }
}
