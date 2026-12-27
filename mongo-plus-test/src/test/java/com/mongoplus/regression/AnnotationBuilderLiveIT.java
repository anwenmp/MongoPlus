package com.mongoplus.regression;

import com.mongodb.BasicDBObject;
import com.mongodb.client.model.fill.*;
import com.mongoplus.aggregate.AggregateWrapper;
import com.mongoplus.aggregate.pipeline.*;
import com.mongoplus.conditions.Wrapper;
import com.mongoplus.conditions.interfaces.query.BaseQueryCondition;
import com.mongoplus.conditions.interfaces.query.condition.ConditionMetaObject;
import com.mongoplus.conditions.interfaces.update.BaseUpdateCondition;
import com.mongoplus.conditions.interfaces.update.field.operations.Holder;
import com.mongoplus.conditions.query.QueryWrapper;
import com.mongoplus.conditions.update.UpdateWrapper;
import com.mongoplus.enums.RegexOptions;
import com.mongoplus.model.Projection;
import com.mongoplus.options.*;
import com.mongoplus.support.SFunction;
import org.bson.Document;
import org.bson.codecs.configuration.CodecRegistry;
import org.bson.conversions.Bson;
import org.junit.jupiter.api.*;

import java.lang.reflect.*;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

@SuppressWarnings("deprecation")
class AnnotationBuilderLiveIT extends Mutation {
    static final SFunction<Row,Object> SCORE=Row::getScore, TAG=Row::getTag, NUMS=Row::getNums, CHANGED=Row::getChanged;

    @TestFactory List<DynamicTest> projections() {
        List<DynamicTest> tests=new ArrayList<>();
        for (Class<?> type:List.of(Projection.class,com.mongoplus.conditions.interfaces.Projection.class)) {
            var builder=api(type,"builder").getReturnType();
            for (var m:methods(type,"chain display none builder"))
                tests.add(test(key(m),m,()->project(type,m)));
            for (var m:methods(builder,"column display none projection value build buildList"))
                tests.add(test(key(m),m,()->project(type,m)));
        }
        return tests;
    }

    void project(Class<?> type,Method m) throws Throwable {
        prepare(data());
        String op=m.getName();
        var t=m.getParameterCount()==0?void.class:m.getParameterTypes()[0];
        Object arg=t==SFunction.class?SCORE:"score";
        Object value=op.equals("none")?0:1;
        Object result;
        if (op.equals("chain")) {
            var second=m.getParameterTypes()[1];
            Object operand=1;
            if (second==Boolean.class) {operand=Boolean.FALSE; value=0;}
            if (second==Object.class) {operand=Document.parse("{$literal:42}");value=operand;}
            result=invoke(m,null,List.of(arg,operand));
        } else if (op.equals("builder")) {
            List<Object> initial=new ArrayList<>();
            initial.add(type.getConstructor(String.class,Object.class).newInstance("score",1));
            var b=invoke(m,null,t==List.class?List.of(initial):List.of());
            if (t!=List.class) b.getClass().getMethod("projection",String.class,Object.class).invoke(b,"score",1);
            result=b.getClass().getMethod("buildList").invoke(b);
        } else if (Modifier.isStatic(m.getModifiers())) result=invoke(m,null,List.of(arg));
        else {
            var builder=api(type,"builder").invoke(null);
            var clazz=builder.getClass();
            if (op.equals("column")||op.equals("value")||op.equals("build")) {
                if (op.equals("column")) invoke(m,builder,List.of(arg));
                else clazz.getMethod("column",String.class).invoke(builder,"score");
                if (op.equals("value")) invoke(m,builder,List.of(1));
                else clazz.getMethod("value",Object.class).invoke(builder,1);
                result=op.equals("build")?invoke(m,builder,List.of()):clazz.getMethod("build").invoke(builder);
            } else {
                if (op.equals("display")||op.equals("none")) {
                    Object fields=t==String[].class?new String[]{"score"}:new SFunction[]{SCORE};
                    invoke(m,builder,List.of(fields));
                } else if (op.equals("projection")) invoke(m,builder,List.of(arg,1));
                else clazz.getMethod("projection",String.class,Object.class).invoke(builder,"score",1);
                result=op.equals("buildList")?invoke(m,builder,List.of()):clazz.getMethod("buildList").invoke(builder);
            }
        }
        List<?> fields=result instanceof List<?> list?list:List.of(result);
        assertEquals(1,fields.size());
        Object one=fields.get(0);
        // The pre-move projection type has no direct wrapper overload. Consume its actual column/value.
        Projection field=one instanceof Projection p?p:new Projection((String)api(type,"getColumn").invoke(one),api(type,"getValue").invoke(one));
        assertEquals("score",field.getColumn());
        assertEquals(value,field.getValue());
        var actual=mapper.list(new QueryWrapper<Row>().project(List.of(field)),Document.class);
        var nativeProjection=new Document("score",value);
        assertEquals(nativeProjection,wire("find").get("projection"));
        assertEquals(raw.find().projection(nativeProjection).into(new ArrayList<>()),actual);
    }

    @TestFactory List<DynamicTest> options() {
        List<DynamicTest> tests=new ArrayList<>();
        for (Class<?> type:List.of(TextSearchOptions.class,com.mongoplus.conditions.interfaces.TextSearchOptions.class))
            tests.add(test(type.getName(),api(type,"to"),()->textSearch(type)));
        for (var type:List.of(PushOptions.class,com.mongoplus.conditions.interfaces.PushOptions.class))
            for (boolean documents:List.of(false,true))
                tests.add(test(type.getName()+documents,documents?api(type,"sortDocument",Document.class):api(type,"sort",Integer.class),
                        ()->pushOptions(type,documents)));
        return tests;
    }

    void textSearch(Class<?> type) throws Throwable {
        prepare(data());
        String index=raw.createIndex(new Document("tag","text"));
        try {
            var options=type.getConstructor().newInstance();
            invoke(api(type,"caseSensitive",Boolean.class),options,List.of(true));
            invoke(api(type,"diacriticSensitive",Boolean.class),options,List.of(true));
            invoke(api(type,"language",String.class),options,List.of("english"));
            var driver=(com.mongodb.client.model.TextSearchOptions)api(type,"to").invoke(options);
            Bson filter=com.mongodb.client.model.Filters.text("blue",driver);
            var result=mapper.list(new QueryWrapper<Row>().custom(filter),Document.class);
            var spec=Document.parse("{$text:{$search:'blue',$language:'english',$caseSensitive:true,$diacriticSensitive:true}}");
            assertEquals(spec,wire("find").get("filter"));
            var wanted=raw.find(spec).into(new ArrayList<>());
            assertEquals(2,wanted.size());
            assertEquals(wanted,result);
        } finally { raw.dropIndex(index); }
    }

    void pushOptions(Class<?> type,boolean documents) throws Throwable {
        var list=data();
        if (documents) list.get(0).put("nums",List.of(new Document("n",2)));
        prepare(list);
        Object source=type.getConstructor().newInstance();
        invoke(api(type,"position",Integer.class),source,List.of(1));
        invoke(api(type,"slice",Integer.class),source,List.of(2));
        var byField=new Document("n",-1);
        if (documents) {
            invoke(api(type,"sortDocument",Document.class),source,List.of(byField));
            assertThrows(IllegalStateException.class,()->invoke(api(type,"sort",Integer.class),source,List.of(1)));
        } else {
            invoke(api(type,"sort",Integer.class),source,List.of(-1));
            assertThrows(IllegalStateException.class,()->invoke(api(type,"sortDocument",Document.class),source,List.of(byField)));
        }
        PushOptions adapted;
        if (source instanceof PushOptions p) adapted=p;
        else {
            var p=(com.mongoplus.conditions.interfaces.PushOptions)source;
            adapted=new PushOptions().position(p.getPosition()).slice(p.getSlice());
            if (documents) adapted.sortDocument(p.getSortDocument()); else adapted.sort(p.getSort());
        }
        var values=documents?List.of(new Document("n",4),new Document("n",3)):List.of(5,8);
        var change=new UpdateWrapper<Row>().eq("_id","r1").push("nums",adapted,values);
        var expected=new Document("$push",new Document("nums",new Document("$each",values)
                .append("$position",1).append("$slice",2).append("$sort",documents?byField:-1)));
        assertTrue(mapper.update(change));
        assertEquals(expected,wire("update").getList("updates",Document.class).get(0).get("u"));
        control.updateOne(new Document("_id","r1"),expected);
        compare();
    }

    @TestFactory List<DynamicTest> aggregation() {
        List<DynamicTest> tests=new ArrayList<>();
        for (var m:methods(FillField.class,"value linear locf of newSelf"))
            if (m.getDeclaringClass()==FillField.class) tests.add(test(key(m),m,()->fill(m)));
        for (var m:methods(UnwindOption.class,"includeArrayIndex"))
            tests.add(test(key(m),m,()->unwind(m)));
        tests.add(test("simple",api(SimpleExpression.class,"toBsonDocument",Class.class,CodecRegistry.class),()->{
            prepare(data());
            var project=new SimpleExpression<>("score",new Document("$add",List.of("$score",4)));
            var bson=project.toBsonDocument(Document.class,raw.getCodecRegistry());
            aggregate(new AggregateWrapper().project(bson),List.of(Document.parse("{$project:{score:{$add:['$score',4]}}}")));
        }));
        return tests;
    }

    void aggregate(AggregateWrapper wrapper,List<Document> pipeline) {
        var actual=mapper.list(wrapper,Document.class);
        assertEquals(pipeline,wire("aggregate").get("pipeline"));
        var expected=raw.aggregate(pipeline).into(new ArrayList<>());
        assertFalse(expected.isEmpty());
        assertEquals(expected,actual);
    }

    void fill(Method method) throws Throwable {
        var docs=data();
        docs.get(0).put("changed",0);
        docs.get(3).put("changed",9);
        prepare(docs);
        var op=method.getName();
        Object field=method.getParameterTypes()[0]==String.class?"changed":CHANGED;
        List<Object> args=new ArrayList<>();
        Object target=null;
        Document output=new Document("changed",new Document("value",5));
        if (op.equals("newSelf")) {
            target=new FillField("changed",new Document("value",1));
            args.add(new Document("changed",new Document()));
            args.add(new Document("value",5));
        } else if (op.equals("of")) args.add(output);
        else {
            args.add(field);
            if (op.equals("value")) args.add(5);
            else output=new Document("changed",new Document("method",op));
        }
        var instance=(FillOutputField)invoke(method,target,args);
        var order=new Document("score",1);
        var stage=new Document("$fill",new Document("sortBy",order).append("output",output));
        aggregate(new AggregateWrapper().fill(FillOptions.fillOptions().sortBy(order),List.of(instance)),List.of(stage));
    }

    void unwind(Method m) throws Throwable {
        var docs=data();
        docs.get(0).put("nums",List.of());
        prepare(docs);
        var options=new UnwindOption().preserveNullAndEmptyArrays(true);
        Object field=m.getParameterTypes()[0]==String.class?"changed":CHANGED;
        invoke(m,options,List.of(field));
        aggregate(new AggregateWrapper().unwind("$nums",options),List.of(
            Document.parse("{$unwind:{path:'$nums',preserveNullAndEmptyArrays:true,includeArrayIndex:'changed'}}")));
        cover(api(UnwindOption.class,"preserveNullAndEmptyArrays",Boolean.class));
    }

    // These overloads derive the operator from their immediate caller's method name.
    ConditionMetaObject eq(QueryWrapper<Row> q,boolean lambda) {
        return lambda?q.getBaseCondition(SCORE,2):q.getBaseCondition("score",2);
    }
    ConditionMetaObject regex(QueryWrapper<Row> q,boolean lambda) {
        return lambda?q.getBaseConditionExtraValue(TAG,"BLUE",RegexOptions.CASE_INSENSITIVE):
                q.getBaseConditionExtraValue("tag","BLUE",RegexOptions.CASE_INSENSITIVE);
    }
    ConditionMetaObject and(QueryWrapper<Row> q) {
        return q.getBaseCondition(new QueryWrapper<Row>().gt("score",1).eq("tag","red"));
    }
    ConditionMetaObject expr(QueryWrapper<Row> q) {
        return q.getBaseCondition(new BasicDBObject("$gt",List.of("$score",2)));
    }
    ConditionMetaObject text(QueryWrapper<Row> q) {
        return q.getBaseConditionExtraValue("blue",new TextSearchOptions().caseSensitive(true));
    }
    ConditionMetaObject inc(UpdateWrapper<Row> u,boolean lambda) {
        return lambda?u.getBaseUpdateCompare(SCORE,9):u.getBaseUpdateCompare("score",9);
    }
    ConditionMetaObject unset(UpdateWrapper<Row> u) {
        return u.getBaseUpdateCompare(List.of("score"));
    }
    ConditionMetaObject pull(UpdateWrapper<Row> u) {
        return u.getBaseUpdateCompare(new QueryWrapper<Row>().eq("nums",2),true);
    }
    ConditionMetaObject push(UpdateWrapper<Row> u,boolean lambda) {
        var options=new PushOptions().position(1);
        return lambda?u.getBaseUpdateCompare(NUMS,List.of(5),options):u.getBaseUpdateCompare("nums",List.of(5),options);
    }

    @TestFactory List<DynamicTest> metadata() {
        var tests=new ArrayList<DynamicTest>();
        for (var method:methods(BaseQueryCondition.class,"getBaseCondition getBaseConditionExtraValue")) {
            if (method.getParameterCount()==3 && method.getParameterTypes()[1]==SFunction.class) continue;
            tests.add(test(key(method),method,()->queryMeta(method)));
        }
        for (var method:methods(BaseUpdateCondition.class,"getBaseUpdateCompare"))
            tests.add(test(key(method),method,()->updateMeta(method)));
        tests.add(test("builder",api(ConditionMetaObject.class,"builder"),()->{
            prepare(data());
            var f=Row.class.getField("score");
            var metadata=ConditionMetaObject.builder().condition("gt").column("score").value(2)
                    .originalClass(Row.class).originalField(f).build();
            assertSame(f,metadata.getOriginalField());
            assertSame(Row.class,metadata.getOriginalClass());
            assertEquals(2,metadata.getValue(Integer.class));
            var found=mapper.list(new QueryWrapper<Row>().addCondition(metadata),Document.class);
            assertEquals(Document.parse("{score:{$gt:2}}"),wire("find").get("filter"));
            assertEquals(raw.find(Document.parse("{score:{$gt:2}}")).into(new ArrayList<>()),found);
            for (var m:methods(ConditionMetaObject.CompareConditionBuilder.class,"build condition column value originalClass originalField"))
                cover(m);
            cover(api(ConditionMetaObject.class,"getValue",Class.class));
        }));
        tests.add(test("nullHolder",api(Holder.class,"isNull",Object.class),()->{
            prepare(data());
            var update=new UpdateWrapper<Row>().eq("_id","r1").setNull("score");
            var marker=update.getUpdateCompareList().get(0).getValue();
            assertNotNull(marker);
            assertNull(Holder.isNull(marker));
            assertEquals(5,Holder.isNull(5));
            assertTrue(mapper.update(update));
            assertEquals(Document.parse("{$set:{score:null}}"),wire("update").getList("updates",Document.class).get(0).get("u"));
            control.updateOne(new Document("_id","r1"),Document.parse("{$set:{score:null}}"));
            compare();
        }));
        return tests;
    }

    void queryMeta(Method method) throws Exception {
        prepare(data());
        var q=new QueryWrapper<Row>();
        Class<?> t=method.getParameterTypes()[0];
        ConditionMetaObject meta;
        Document expected;
        String index=null;
        if (method.getParameterCount()==6) {
            var id=new org.bson.types.ObjectId();
            raw.insertOne(new Document("_id",id).append("score",7));
            meta=q.getBaseCondition("eq","_id",id.toHexString(),Row.class,Row.class.getField("id"),null);
            expected=new Document("_id",new Document("$eq",id));
        } else if (t==Wrapper.class) {
            meta=and(q);
            expected=Document.parse("{$and:[{score:{$gt:1}},{tag:{$eq:'red'}}]}");
        } else if (t==Object.class && method.getParameterCount()==1) {
            meta=expr(q);
            expected=Document.parse("{$expr:{$gt:['$score',2]}}");
        } else if (t==Object.class) {
            index=raw.createIndex(new Document("tag","text"));
            meta=text(q);
            expected=Document.parse("{$text:{$search:'blue',$caseSensitive:true}}");
        } else if (method.getParameterCount()==2) {
            meta=eq(q,t==SFunction.class);
            expected=Document.parse("{score:{$eq:2}}");
        } else {
            meta=regex(q,t==SFunction.class);
            assertEquals(RegexOptions.CASE_INSENSITIVE,meta.getExtraValue(RegexOptions.class));
            cover(api(ConditionMetaObject.class,"getExtraValue",Class.class));
            expected=Document.parse("{tag:{$regex:'BLUE',$options:'i'}}");
        }
        try {
            var found=mapper.list(q.addCondition(meta),Document.class);
            var sent=wire("find").get("filter",Document.class);
            assertEquals(expected,sent);
            var nativeRows=raw.find(expected).into(new ArrayList<>());
            assertFalse(nativeRows.isEmpty());
            assertEquals(nativeRows,found);
        } finally { if (index!=null) raw.dropIndex(index); }
    }

    void updateMeta(Method m) {
        prepare(data());
        var u=new UpdateWrapper<Row>().eq("_id","r1");
        var t=m.getParameterTypes()[0];
        ConditionMetaObject meta;
        Document delta;
        if (m.getParameterCount()==1) {
            meta=unset(u);
            delta=Document.parse("{$unset:{score:''}}");
        } else if (t==Object.class) {
            meta=pull(u);
            delta=Document.parse("{$pull:{nums:2}}");
        } else if (m.getParameterCount()==2) {
            meta=inc(u,t==SFunction.class);
            delta=Document.parse("{$inc:{score:9}}");
        } else {
            meta=push(u,t==SFunction.class);
            delta=Document.parse("{$push:{nums:{$each:[5],$position:1}}}");
        }
        assertTrue(mapper.update(u.addUpdateCondition(meta)));
        var sent=wire("update").getList("updates",Document.class).get(0);
        assertTrue(sent.get("u",Document.class).containsKey(delta.keySet().iterator().next()));
        control.updateOne(new Document("_id","r1"),delta);
        compare();
    }
}
