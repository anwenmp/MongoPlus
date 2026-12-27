package com.mongoplus.regression;

import com.mongodb.MongoCommandException;
import com.mongodb.client.model.BsonField;
import com.mongoplus.aggregate.AggregateWrapper;
import com.mongoplus.aggregate.pipeline.Accumulators;
import com.mongoplus.support.SFunction;
import org.bson.Document;
import org.junit.jupiter.api.*;

import java.lang.reflect.*;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

class AccumulatorLiveIT extends Live {
    static final SFunction<Row,Object> OUT=Row::getChanged, N=Row::getScore, OBJ=Row::getItems;

    @Override void seed() {
        var rows = data();
        for (var row:rows) row.append("items",new Document("k"+row.get("score"),row.get("score")));
        raw.insertMany(rows);
    }

    @TestFactory List<DynamicTest> group() {
        List<DynamicTest> tests = new ArrayList<>();
        for (Method m:Accumulators.class.getDeclaredMethods())
            if (Modifier.isPublic(m.getModifiers()) && Modifier.isStatic(m.getModifiers()) && !m.isSynthetic())
                tests.add(test(key(m),m,()->run(m)));
        return tests;
    }

    void run(Method m) throws Throwable {
        String op = m.getName();
        var p = Arrays.asList(m.getParameterTypes());
        List<Object> args = new ArrayList<>();
        String resultField = p.isEmpty()?"count":"changed";
        if (!p.isEmpty()) args.add(p.get(0)==String.class?resultField:OUT);
        Object expression;
        if (op.equals("accumulator")) {
            String init="function(){return 0;}", step="function(s){return s+1;}",
                    merge="function(x,y){return x+y;}", finish="function(x){return x;}";
            var js = new Document("init",init).append("initArgs",List.of()).append("accumulate",step)
                    .append("accumulateArgs",List.of()).append("merge",merge).append("lang","js");
            args.add(init);
            if (p.contains(List.class)) args.add(List.of());
            args.add(step);
            if (p.contains(List.class)) args.add(List.of());
            args.add(merge);
            if (p.size()>4) { args.add(finish); js.put("finalize",finish); }
            if (p.size()==6 || p.size()==8) args.add("js");
            expression=js;
        } else if (p.isEmpty()) expression=1;
        else if (op.equals("count")) {
            expression = new Document();
            if (p.size()>1) args.add(expression);
        } else {
            boolean sorted=op.startsWith("top") || op.startsWith("bottom");
            boolean n=op.endsWith("N");
            boolean object=op.equals("mergeObjects");
            var order = new Document("score",1);
            if (sorted) args.add(order);
            if (n) args.add(2);
            var input = p.get(p.size()-1);
            String path = object?"$items":"$score";
            SFunction<Row,Object> getter = object?OBJ:N;
            if (input==SFunction[].class) args.add(new SFunction[]{getter});
            else if (input==String[].class) args.add(new String[]{path});
            else if (input==SFunction.class) args.add(getter);
            else args.add(path);
            expression = path;
            if (input.isArray()) {
                if (object) expression=new Document("$mergeObjects",List.of(path));
                else if (op.equals("push")) expression=new Document("score",path);
                else expression=List.of(path);
            }
            if (sorted) {
                var body = new Document("sortBy",order).append("output",expression);
                if (n) body.append("n",2);
                expression=body;
            } else if (n) expression=new Document("input",expression).append("n",2);
        }
        var group = new Document("_id","$tag").append(resultField,new Document("$"+op,expression));
        var pipeline = List.of(Document.parse("{$sort:{score:1}}"),new Document("$group",group),Document.parse("{$sort:{_id:1}}"));
        List<Document> expected;
        try {
            expected=raw.aggregate(pipeline).into(new ArrayList<>());
        } catch (MongoCommandException e) {
            if (!Set.of(13,15952,168,8000,31264,4660800).contains(e.getCode())) throw e;
            Assumptions.abort("NOT_RUN native $"+op+" code "+e.getCode());
            return;
        }
        var field = (BsonField)invoke(m,null,args);
        var agg = new AggregateWrapper().sortAsc(N).group("$tag",field).sortAsc("_id");
        var found = mapper.list(agg,Document.class);
        assertEquals(pipeline,commands.get(commands.size()-1).get("pipeline"));
        assertEquals(2,expected.size());
        if (op.equals("addToSet")) {
            for (var groupRows:List.of(found,expected))
                for (var row:groupRows) row.getList(resultField,Integer.class).sort(Integer::compareTo);
        }
        assertEquals(expected,found);
    }
}
