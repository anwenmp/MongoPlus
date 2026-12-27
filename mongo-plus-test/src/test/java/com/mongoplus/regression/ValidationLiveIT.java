package com.mongoplus.regression;

import com.mongoplus.toolkit.*;
import com.mongoplus.toolkit.builder.CompareToBuilder;
import com.mongoplus.conditions.query.QueryWrapper;
import com.mongoplus.conditions.update.UpdateWrapper;
import org.bson.*;
import org.junit.jupiter.api.*;
import java.lang.reflect.*;
import java.util.*;
import java.util.function.Supplier;
import static org.junit.jupiter.api.Assertions.*;

class ValidationLiveIT extends Derived {
    @TestFactory List<DynamicTest> functions(){
        var cases=new ArrayList<DynamicTest>();
        for(var cls:List.of(Assert.class,CompareToBuilder.class,ArrayUtils.class,CollUtil.class,BsonUtil.class))
            for(var m:cls.getDeclaredMethods())if(Modifier.isPublic(m.getModifiers())&&!m.isSynthetic()){
                cases.add(test(key(m),m,()->{
                    raw.updateOne(new Document("_id","r1"),new Document("$unset",new Document("derived",1)));
                    reset();
                    if(cls==Assert.class)validate(m);
                    else if(cls==CompareToBuilder.class)order(m);
                    else if(cls==BsonUtil.class)bson(m);
                    else collections(m);
                }));
            }
        return cases;
    }

    void validate(Method m)throws Throwable{
        var source=mapper.getById("r1");
        String op=m.getName();
        var p=m.getParameterTypes();
        boolean pre=op.equals("isAssignable")||op.equals("isInstanceOf")||op.equals("doesNotContain");
        for(boolean valid:List.of(false,true)){
            var args=new ArrayList<Object>();
            if(pre)args.add(op.equals("doesNotContain")?source.tag:Number.class);
            Object input=switch(op){
                case "isInstanceOf" -> valid?source.score:source.tag;
                case "isAssignable" -> valid?source.score.getClass():source.tag.getClass();
                case "doesNotContain" -> valid?"blue":"red";
                case "notNull" -> valid?source.id:null;
                case "isNull" -> valid?null:source.id;
                case "isTrue","state" -> source.score==(valid?1:2);
                case "hasLength","hasText" -> valid?source.tag:"";
                case "notEmpty","noNullElements" -> {
                    if(p[0]==Map.class)yield valid?Map.of("tag",source.tag):Map.of();
                    var list=valid?source.nums:op.equals("notEmpty")?List.of():Collections.singletonList(null);
                    yield p[0].isArray()?list.toArray():list;
                }
                default -> throw new AssertionError(op);
            };
            args.add(input);
            if(args.size()<p.length)args.add(p[p.length-1]==String.class?"denied":(Supplier<String>)()->"denied");
            if(valid)invoke(m,null,args);
            else {
                if(op.equals("state"))assertThrows(IllegalStateException.class,()->invoke(m,null,args));
                else assertThrows(IllegalArgumentException.class,()->invoke(m,null,args));
            }
        }
        assertEquals(raw.find(new Document("_id","r1")).first(),ReadLiveIT.document(source));
        persist(source.tag,"red");
    }

    static class Rank { int score; Rank(int n){score=n;} }
    void order(Method m)throws Throwable{
        var a=mapper.getById("r1").score;
        var b=mapper.getById("r2").score;
        var builder=new CompareToBuilder();
        var args=new ArrayList<Object>();
        String op=m.getName();
        if(op.equals("reflectionCompare")){
            args.add(new Rank(a));args.add(new Rank(b));
            for(int i=2;i<m.getParameterCount();i++){
                var t=m.getParameterTypes()[i];
                args.add(t==boolean.class?false:t==Class.class?Object.class:t.isArray()?new String[0]:List.of());
            }
        }else if(op.equals("append")){
            var t=m.getParameterTypes()[0];
            var c=t.isArray()?t.getComponentType():t;
            for(int n:List.of(a,b)){
                Object value=switch(c.getName()){
                    case "byte" -> (byte)n;case "long" -> (long)n;case "short" -> (short)n;
                    case "float" -> (float)n;case "double" -> (double)n;case "char" -> (char)('a'+n);
                    case "boolean" -> n>1;default -> n;
                };
                if(t.isArray()){var array=Array.newInstance(c,1);Array.set(array,0,value);args.add(array);}
                else args.add(value);
            }
            if(m.getParameterCount()==3)args.add(Comparator.<Integer>naturalOrder());
        }else if(op.equals("appendSuper"))args.add(Integer.compare(a,b));
        else builder.append(a,b);
        var v=invoke(m,Modifier.isStatic(m.getModifiers())?null:builder,args);
        com.mongoplus.toolkit.builder.Builder<Integer> contract=builder;
        int cmp=Integer.signum(v instanceof CompareToBuilder?contract.build():(Integer)v);
        if(v instanceof CompareToBuilder) cover(api(com.mongoplus.toolkit.builder.Builder.class,"build"));
        assertEquals(-1,cmp);
        var sorted=mapper.list(new QueryWrapper<Row>().order("score",-cmp),Document.class);
        assertEquals(raw.find().sort(new Document("score",1)).into(new ArrayList<>()),sorted);
    }

    void collections(Method m)throws Throwable{
        var nums=mapper.getById("r1").nums;
        String op=m.getName();
        var t=m.getParameterTypes()[0];
        Object arg=t==Map.class?Map.of("nums",nums):t==Collection.class?nums:nums.toArray();
        var args=new ArrayList<>(List.of(arg));
        if(m.getParameterCount()>1)args.add(2);
        if(m.getParameterCount()>2)args.add(1);
        Object out=invoke(m,null,args);
        if(out instanceof Object[] array)out=List.of(array);
        persist(out,switch(op){
            case "arrayToList","toObjectArray" -> List.of(1,2);
            case "indexOf" -> 1;
            case "isEmpty" -> false;
            default -> true;
        });
    }

    void bson(Method m)throws Throwable{
        var doc=new Document("score",2);
        String op=m.getName();
        var args=new ArrayList<Object>();
        switch(op){
            case "addToMap" -> args.addAll(List.of(new Document(),"score",2));
            case "addToMapByKey" -> args.addAll(List.of("filter",new Document("filter",new Document()),"score",2));
            case "addAllToMap" -> args.addAll(List.of(new Document(),doc));
            case "get","hasValue" -> args.addAll(List.of(doc,"score"));
            case "contains" -> args.addAll(List.of(doc,"score",2));
            case "getIdsCondition" -> args.add(List.of("r2"));
            case "resolveValue" -> args.addAll(List.of(new Document("data",doc),"data.score"));
            case "merge" -> args.add(new Document[]{new Document(),doc});
            case "isJsonArray" -> args.add("[1,2]");
            case "isJsonDocument" -> args.add(doc.toJson());
            case "removeFrom" -> args.addAll(List.of(doc.append("extra","ignore"),"extra"));
            case "removeNullId" -> args.add(doc.append("_id",null));
            case "nullSafeEquals" -> args.addAll(List.of(doc,new Document("score",2)));
            case "simpleToBsonValue" -> args.add(2);
            case "toJavaType" -> args.add(new BsonInt32(2));
            case "asCollection" -> args.add(new Integer[]{2});
            default -> {args.add(doc);if(m.getParameterCount()==2)args.add(raw.getCodecRegistry());}
        }
        Object result=invoke(m,null,args);
        if(result instanceof Boolean b){assertTrue(b);result=doc;}
        if(m.getReturnType()==void.class)result=args.get(0);
        if(result instanceof Collection<?> items)result=items.iterator().next();
        if(result instanceof BsonInt32 n)result=n.getValue();
        if(result instanceof Map<?,?> map && !(result instanceof org.bson.conversions.Bson))result=new Document((Map)map);
        var filter=result instanceof org.bson.conversions.Bson bson?bson:new Document("score",result);
        var rows=mapper.list(new QueryWrapper<Row>().custom(filter),Document.class);
        assertEquals(List.of(data().get(1)),rows);
        assertEquals(raw.find(new Document("score",2)).into(new ArrayList<>()),rows);
        assertEquals(filter.toBsonDocument(),wire("find").get("filter",Document.class).toBsonDocument());
    }
}
