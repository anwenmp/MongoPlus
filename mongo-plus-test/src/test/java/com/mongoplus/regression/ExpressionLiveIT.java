package com.mongoplus.regression;

import com.mongodb.MongoCommandException;
import com.mongoplus.aggregate.AggregateWrapper;
import com.mongoplus.conditions.update.UpdateWrapper;
import com.mongoplus.support.SFunction;
import org.bson.Document;
import org.junit.jupiter.api.*;
import java.lang.reflect.*;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

class ExpressionLiveIT extends Live {
    static final SFunction<Row,Object> SCORE = Row::getScore;
    static final SFunction<Row,Object> TAG = Row::getTag;
    static final SFunction<Row,Object> ITEMS = Row::getItems;
    static final SFunction<Row,Object> XY = Row::getXy;
    static final SFunction<Row,Object> LOC = Row::getLoc;
    static final SFunction<Row,Object> CHANGED = Row::getChanged;

    @Override void seed() {
        var rows = data();
        for (var d:rows) {
            d.put("loc","2024-02-29");
            d.put("xy","UTC");
            d.put("changed",new Date(1709164800000L));
            d.put("items",new Document("v",d.get("score")));
            d.put("oid","65dfc880aabbccddee001122");
        }
        raw.insertMany(rows);
    }

    @TestFactory List<DynamicTest> expressions() {
        List<DynamicTest> tests = new ArrayList<>();
        for (var type:List.of(com.mongoplus.conditions.operation.ConditionOperators.class,
                com.mongoplus.conditions.interfaces.ConditionOperators.class)) {
            for (var m:type.getDeclaredMethods()) {
                if (Modifier.isPublic(m.getModifiers()) && Modifier.isStatic(m.getModifiers()) && !m.isSynthetic())
                    tests.add(test(key(m),m,()->run(m)));
            }
        }
        return tests;
    }

    private void run(Method m) throws Throwable {
        List<Object> args = new ArrayList<>();
        String op = m.getName();
        var p = Arrays.asList(m.getParameterTypes());
        var first = p.get(0);
        boolean lambda = first==SFunction.class;
        Object expected;
        boolean reject = false;
        if (op.startsWith("each")) {
            push(m,op,p,args);
            return;
        }
        switch (op) {
            case "abs" -> { args.add(-4); expected = new Document("$abs",-4); }
            case "cond","condArray" -> {
                var test = Document.parse("{$gt:['$score',2]}");
                if (p.size()==4) args.addAll(List.of("gt",List.of("$score",2))); else args.add(test);
                args.addAll(List.of("high","low"));
                expected = new Document("$cond",p.size()==3 && op.equals("condArray") ? List.of(test,"high","low") :
                        new Document("if",test).append("then","high").append("else","low"));
            }
            case "add","sum","multiply","multiplyLambda" -> {
                if (first==SFunction[].class) args.add(new SFunction[]{SCORE,SCORE});
                else if (first==Object[].class) args.add(new String[]{"$score","$score"});
                else if (op.endsWith("Lambda")) args.add(List.of(SCORE,SCORE));
                else args.add(List.of("$score","$score"));
                expected = new Document("$"+op.replace("Lambda",""),List.of("$score","$score"));
            }
            case "ifNull" -> {
                var values = List.of("$absent","$score");
                args.add(first.isArray()?values.toArray():values);
                expected = new Document("$ifNull",values);
            }
            case "substrBytes" -> {
                args.add(lambda?TAG:"$tag");
                args.addAll(List.of(0,2));
                expected = new Document("$substrBytes",List.of("$tag",0,2));
            }
            case "mergeObjects","mergeObjectsLambda","mergeObjectsOption","mergeObjectsLambdaOption" -> {
                reject = (op.equals("mergeObjects") && lambda) || op.equals("mergeObjectsLambda");
                String field = reject?"items":"$items";
                boolean list = first==Collection.class || first.isArray();
                if (first.isArray()) args.add(new Object[]{field});
                else if (list) args.add(op.contains("Lambda")?List.of(ITEMS):List.of(field));
                else args.add(lambda?ITEMS:field);
                expected = new Document("$mergeObjects",list?List.of(field):field);
            }
            case "dateToString" -> {
                Document spec = new Document("date","$changed");
                if (p.size()>1) { spec.put("format","%Y-%m-%d"); args.add("%Y-%m-%d"); }
                args.add(p.contains(SFunction.class)?CHANGED:"$changed");
                if (p.size()>2) { spec.put("timezone","UTC"); args.add("UTC"); }
                if (p.size()>3) { spec.put("onNull","absent"); args.add("absent"); }
                expected = new Document("$dateToString",spec);
            }
            case "dateFromString" -> {
                Document spec = new Document("dateString","$loc");
                args.add(lambda?LOC:"$loc");
                if (p.size()==2) {
                    boolean zoneField = p.get(1)==SFunction.class;
                    args.add(zoneField?XY:"UTC");
                    spec.put("timezone",zoneField?"$xy":"UTC");
                } else if (p.size()==5) {
                    args.addAll(List.of("%Y-%m-%d","UTC","error","absent"));
                    spec.append("format","%Y-%m-%d").append("timezone","UTC").append("onError","error").append("onNull","absent");
                }
                expected = new Document("$dateFromString",spec);
            }
            default -> {
                assertTrue(op.startsWith("to"),op);
                boolean id = op.equals("toObjectId");
                String field = id?"$oid":op.equals("toDate")?"$changed":"$score";
                SFunction<Row,Object> getter = id ? Row::getOid : op.equals("toDate")?CHANGED:SCORE;
                args.add(lambda?getter:field);
                expected = new Document("$"+op,field);
            }
        }
        var expr = invoke(m,null,args);
        var agg = new AggregateWrapper().project(new Document("answer",expr));
        var stages = List.of(new Document("$project",new Document("answer",expected)));
        if (reject) {
            // These two legacy overloads explicitly emit literal names. Both operations must be rejected.
            var error = assertThrows(MongoCommandException.class,()->mapper.list(agg,Document.class));
            assertEquals(stages,commands.get(0).get("pipeline"));
            var nativeError = assertThrows(MongoCommandException.class,()->raw.aggregate(stages).first());
            assertEquals(nativeError.getCode(),error.getCode());
            assertTrue(error.getErrorMessage().contains("$mergeObjects"));
            assertEquals(raw.find().into(new ArrayList<>()),mapper.list(Document.class));
            return;
        }
        var actual = mapper.list(agg,Document.class);
        var sent = wire("aggregate");
        var reference = raw.aggregate(stages).into(new ArrayList<>());
        assertEquals(stages,sent.get("pipeline"));
        assertEquals(reference,actual);
    }

    void push(Method m,String op,List<Class<?>> p,List<Object> args) throws Throwable {
        var expected = new Document("$each",List.of(7,6));
        if (p.size()==2) {
            int n = op.equals("eachSlice")?3:1;
            args.add(n);
            expected.append("$"+op.substring(4).toLowerCase(Locale.ROOT),n);
        }
        args.add(p.contains(Object[].class)?new Object[]{7,6}:List.of(7,6));
        var id = new Document("_id",key(m));
        var nativeId = new Document("_id","native_"+key(m));
        for (var filter:List.of(id,nativeId))
            raw.insertOne(new Document(filter).append("nums",List.of(1,2)));
        reset();
        var expression = invoke(m,null,args);
        var patch = new Document("$push",new Document("nums",expression));
        mapper.update(new UpdateWrapper<Row>().eq("_id",key(m)).updateCustom(patch));
        var nativePatch = new Document("$push",new Document("nums",expected));
        assertEquals(nativePatch,wire("update").getList("updates",Document.class).get(0).get("u"));
        raw.updateOne(nativeId,nativePatch);
        assertEquals(raw.find(nativeId).first().get("nums"),raw.find(id).first().get("nums"));
        raw.deleteMany(new Document("_id",new Document("$in",List.of(id.get("_id"),nativeId.get("_id")))));
    }
}
