package com.mongoplus.regression;

import com.mongodb.BasicDBObject;
import com.mongoplus.aggregate.AggregateWrapper;
import com.mongoplus.annotation.collection.CollectionName;
import com.mongoplus.annotation.comm.EnumValue;
import com.mongoplus.conditions.query.QueryWrapper;
import com.mongoplus.function.*;
import com.mongoplus.model.MutablePair;
import com.mongoplus.model.Pair;
import com.mongoplus.model.aggregate.Field;
import com.mongoplus.mapping.TypeInformation;
import com.mongoplus.support.SFunction;
import com.mongoplus.toolkit.*;
import org.bson.Document;
import org.junit.jupiter.api.*;
import java.lang.reflect.Method;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

class FieldsLiveIT extends Mutation {
    @CollectionName("children") public static class Child {
        public Integer value;
        public Integer getValue(){return value;}
    }
    public static class Parent {
        public Child nested;
        public Child getNested(){return nested;}
    }
    public static class Integers extends ArrayList<Integer>{}
    enum Kind { RED; @EnumValue public final String label="red"; }
    final SFunction<Row,Integer> score=Row::getScore;
    final SFunction<Parent,Child> root=Parent::getNested;
    final SFunction<Child,Integer> prop=Child::getValue;

    void lookup(String path,int match) {
        var found=mapper.list(new QueryWrapper<Row>().eq(path,match),Document.class);
        assertEquals(List.of(data().get(match-1)),found);
        assertEquals(raw.find(new Document("score",match)).into(new ArrayList<>()),found);
        assertEquals(name,wire("find").get("find"));
    }

    @TestFactory List<DynamicTest> names(){
        var tests=new ArrayList<DynamicTest>();
        for(var m:SFunction.class.getDeclaredMethods())if(m.getName().startsWith("get")&&java.lang.reflect.Modifier.isPublic(m.getModifiers())){
            tests.add(test(key(m),m,()->{
                prepare(data());
                var args=new ArrayList<Object>();
                for(var t:m.getParameterTypes())args.add(t==SFunction.class?score:t==String.class?"":0);
                Object v=invoke(m,score,args);
                if(v instanceof Class<?> c)assertEquals(m.getName().equals("getImplClass")?Row.class:Integer.class,c);
                else if(v instanceof java.lang.reflect.Field f)assertEquals(Row.class.getField("score"),f);
                else if(v instanceof java.lang.invoke.SerializedLambda l)assertEquals("getScore",l.getImplMethodName());
                else assertEquals(switch(m.getName()){
                    case "getMethodName" -> "getScore";
                    case "getFieldNameLineOption" -> "$score";
                    default -> "score";
                },v);
                lookup(score.getFieldNameLine(),2);
            }));
        }
        for(int k=0;k<3;k++){
            int mode=k;
            var method=switch(k){
                case 0 -> api(FieldChain.class,"of",SFunction.class);
                case 1 -> api(FreeFieldChain.class,"create");
                default -> api(FunctionUtil.class,"builderFunction",List.class);
            };
            tests.add(test("nested-"+mode,method,()->nested(mode)));
        }
        return tests;
    }

    void nested(int mode)throws Throwable{
        var rows=data();
        rows.get(1).append("nested",Document.parse("{value:{children:{score:2}}}"));
        prepare(rows);
        var type=mode==0?FieldChain.class:mode==1?FreeFieldChain.class:FunctionUtil.FunctionBuilder.class;
        var chain=switch(mode){
            case 0 -> FieldChain.of(root).then(prop).then(Child.class).then("score");
            case 1 -> FreeFieldChain.create().append(root).append(prop).append(Child.class).append("score");
            default -> FunctionUtil.builderFunction(List.of(root)).add(prop).add(Child.class).add("score");
        };
        String expected="nested.value.children.score";
        for(var m:methods(type,"build buildOption")){
            boolean prefixed=m.getName().equals("buildOption")||m.getParameterCount()==1;
            String key=(String)invoke(m,chain,m.getParameterCount()==0?List.of():List.of(true));
            assertEquals(prefixed?"$"+expected:expected,key);
            if(prefixed){
                var stage=new Document("$match",new Document("$expr",new Document("$eq",List.of(key,2))));
                var found=mapper.list(new AggregateWrapper().custom(stage),Document.class);
                assertEquals(List.of(stage),commands.get(commands.size()-1).get("pipeline"));
                assertEquals(List.of(rows.get(1)),found);
                assertEquals(raw.aggregate(List.of(stage)).into(new ArrayList<>()),found);
            }else{
                var found=mapper.list(new QueryWrapper<Row>().eq(key,2),Document.class);
                assertEquals(List.of(rows.get(1)),found);
                assertEquals(raw.find(new Document(expected,2)).into(new ArrayList<>()),found);
            }
        }
        for(var m:methods(type,"then append add"))cover(m);
        assertEquals("score",FunctionUtil.builderFunction().add(score).build());
        assertEquals("score",FunctionUtil.getFieldName(score));
        assertEquals("$score",FunctionUtil.getFieldNameOption(score));
        for(var m:methods(FunctionUtil.class,"getFieldName getFieldNameOption"))cover(m);
        cover(api(FunctionUtil.class,"builderFunction"));
    }

    @TestFactory List<DynamicTest> reflection(){
        var tests=new ArrayList<DynamicTest>();
        for(var m:methods(ClassTypeUtil.class,"getAllCustomFieldClasses getAllFieldClasses getClassByFieldType getClassFieldValue getClassFromType "+
                "getFieldName getFieldNameAndCheck getFields getIdByEntity getInstanceByClass getListClass getListGenericType isAnonymousClass isItCustomType isTargetClass")){
            tests.add(test(key(m),m,()->{
                prepare(data());
                var row=mapper.getById("r2");
                var field=Row.class.getField("nums");
                var nested=Parent.class.getField("nested");
                var op=m.getName();
                var t=m.getParameterTypes()[0];
                var args=switch(op){
                    case "getAllCustomFieldClasses","getAllFieldClasses" -> List.<Object>of(Parent.class);
                    case "getClassByFieldType" -> List.<Object>of(field);
                    case "isItCustomType" -> List.<Object>of(nested);
                    case "getClassFieldValue" -> List.<Object>of(row,"score");
                    case "getClassFromType" -> List.<Object>of(field.getGenericType());
                    case "getFieldName","getFieldNameAndCheck" -> List.<Object>of(TypeInformation.of(row),"$score");
                    case "getIdByEntity" -> List.<Object>of(row,true);
                    case "getListClass" -> List.<Object>of(new Integers());
                    case "getListGenericType" -> List.<Object>of(t==Class.class?Integers.class:t==java.lang.reflect.Field.class?field:field.getGenericType());
                    case "isTargetClass" -> List.<Object>of(List.class,ArrayList.class);
                    default -> List.<Object>of(Row.class);
                };
                Object v=invoke(m,null,args);
                switch(op){
                    case "getAllCustomFieldClasses","getAllFieldClasses" -> {
                        assertTrue(((List<?>)v).contains(Child.class));
                        assertTrue(CustomClassUtil.isCustomObject(Child.class));
                        cover(api(CustomClassUtil.class,"isCustomObject",Class.class));
                    }
                    case "getFields" -> assertTrue(((List<?>)v).contains(field));
                    case "getClassByFieldType","getListClass","getListGenericType" -> assertEquals(Integer.class,v);
                    case "getClassFromType" -> assertEquals(List.class,v);
                    case "getInstanceByClass" -> assertInstanceOf(Row.class,v);
                    case "getClassFieldValue" -> assertEquals(2,v);
                    case "getIdByEntity" -> assertEquals("r2",v);
                    case "getFieldName","getFieldNameAndCheck" -> assertEquals("score",v);
                    case "isTargetClass","isItCustomType" -> assertEquals(true,v);
                    case "isAnonymousClass" -> assertEquals(false,v);
                    default -> fail(op);
                }
                assertEquals(raw.find(new Document("_id","r2")).first(),ReadLiveIT.document(row));
                lookup(op.startsWith("getFieldName")?v.toString():"score",row.score);
            }));
        }
        tests.add(test("enumField",api(EnumUtil.class,"getFieldInformation",Object.class),()->{
            prepare(data());
            var field=EnumUtil.getFieldInformation(Kind.RED);
            assertEquals("label",field.getName());
            var rows=mapper.list(new QueryWrapper<Row>().eq("tag",field.getValue()),Document.class);
            assertEquals(raw.find(new Document("tag","red")).into(new ArrayList<>()),rows);
        }));
        return tests;
    }

    @TestFactory List<DynamicTest> helpers(){
        var tests=new ArrayList<DynamicTest>();
        for(var m:methods(ConditionUtil.class,"getUpdate getUpdateCondition")){
            tests.add(test(key(m),m,()->{
                prepare(data());
                var row=CrudLiveIT.row("r2",20);
                var args=new ArrayList<Object>();
                if(m.getParameterCount()==3)args.add(new QueryWrapper<Row>().eq("_id","r2").getConditionMetaObjects());
                args.add(row);args.add(base.getMongoConverter());
                var parts=(MutablePair<?,?>)invoke(m,null,args);
                var doc=ReadLiveIT.document(row);
                var nativeFilter=ExecuteUtil.getFilter(doc);
                assertEquals(new BasicDBObject("_id","r2"),nativeFilter);
                assertFalse(doc.containsKey("_id"));
                var changed=base.getExecute().executeUpdateOne(new MutablePair<>((BasicDBObject)parts.getLeft(),
                        (BasicDBObject)parts.getRight()),null,raw);
                assertEquals(1,changed.getModifiedCount());
                control.updateOne(nativeFilter,new Document("$set",doc));
                wire("update");compare();
                cover(api(ExecuteUtil.class,"getFilter",Map.class));
            }));
        }
        for(var m:methods(AggregateUtil.class,"options aggregateOptions")){
            tests.add(test(key(m),m,()->{
                prepare(data());
                var stages=List.of(Document.parse("{$sort:{score:-1}}"));
                var cursor=base.getExecute().executeAggregate(stages,Document.class,raw);
                var opt=new AggregateWrapper().allowDiskUse(true).batchSize(2);
                invoke(m,null,List.of(cursor,opt.getAggregateOptions()));
                var actual=cursor.into(new ArrayList<>());
                var cmd=wire("aggregate");
                assertEquals(stages,cmd.get("pipeline"));
                assertEquals(true,cmd.get("allowDiskUse"));
                assertEquals(2,cmd.get("cursor",Document.class).get("batchSize"));
                assertEquals(control.find().sort(new Document("score",-1)).into(new ArrayList<>()),actual);
            }));
        }
        for(var m:methods(Field.class,"of ofNotField")){
            tests.add(test(key(m),m,()->{
                prepare(data());
                var getter=(SFunction<Row,Integer>)Row::getChanged;
                boolean prefixed=m.getParameterTypes()[0]==SFunction.class&&m.getName().equals("of");
                var args=new ArrayList<Object>();
                if(m.getParameterCount()==3)args.add(false);
                args.add(m.getParameterTypes()[0]==String.class?"changed":getter);
                args.add("$score");
                var f=(Field<?>)invoke(m,null,args);
                assertEquals(prefixed?"$changed":"changed",f.getName());
                var agg=new AggregateWrapper();
                var stage=new Document("$addFields",new Document("changed","$score"));
                if(prefixed){
                    raw.updateMany(new Document(),Document.parse("{$set:{changed:2}}"));
                    stage=new Document("$addFields",new Document("score","$changed"));
                    agg.custom(new Document("$addFields",new Document("score",f.getName())));
                }else agg.addFields(f);
                var rows=mapper.list(agg,Document.class);
                var cmd=wire("aggregate");
                assertEquals(List.of(stage),cmd.get("pipeline"));
                assertEquals(raw.aggregate(List.of(stage)).into(new ArrayList<>()),rows);
            }));
        }
        tests.add(test("pair",api(Pair.class,"of",Object.class,Object.class),()->{
            prepare(data());
            var pair=Pair.of("score",2);
            var mutable=MutablePair.of((SFunction<Row,Object>)Row::getScore,1);
            assertEquals(1,mutable.setValue(2));
            assertEquals(pair.getLeft(),mutable.getKey());assertEquals(pair.getRight(),mutable.getValue());
            assertEquals(0,pair.compareTo(MutablePair.of("score",2)));
            lookup(mutable.getKey(),mutable.getValue());
            for(var m:methods(Pair.class,"getKey getValue getLeft getRight compareTo of"))cover(m);
            for(var m:methods(MutablePair.class,"of setValue"))cover(m);
        }));
        return tests;
    }
}
