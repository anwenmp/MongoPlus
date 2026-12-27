package com.mongoplus.regression;

import com.mongoplus.aggregate.AggregateWrapper;
import com.mongoplus.aggregate.pipeline.*;
import com.mongoplus.model.Order;
import com.mongoplus.support.SFunction;
import org.bson.Document;
import org.bson.conversions.Bson;
import org.junit.jupiter.api.*;

import java.lang.reflect.*;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

class PipelineLiveIT extends Live {
    static final SFunction<Row,Object> SCORE=Row::getScore, DATE=Row::getChanged;

    @Override void seed() {
        var rows=data();
        for (var row:rows) row.put("changed",new Date(1709208000000L));
        raw.insertMany(rows);
        raw.createIndex(new Document("tag","text"));
    }

    @TestFactory List<DynamicTest> pipeline() {
        List<DynamicTest> tests=new ArrayList<>();
        for (var api:List.of(Sorts.class,AggregateOperator.class))
            for (Method m:api.getDeclaredMethods())
                if (Modifier.isPublic(m.getModifiers()) && Modifier.isStatic(m.getModifiers()) && !m.isSynthetic())
                    tests.add(test(key(m),m,()->run(m)));
        return tests;
    }

    void run(Method m) throws Throwable {
        String op=m.getName();
        var p=Arrays.asList(m.getParameterTypes());
        var t=p.get(0);
        var agg=new AggregateWrapper();
        List<Document> stages=new ArrayList<>();
        var args=new ArrayList<Object>();
        if (m.getDeclaringClass()==Sorts.class) {
            Document sort=new Document();
            if (op.equals("orderBy")) {
                var keys=new Bson[]{new Document("tag",1),new Document("score",-1)};
                if (t==Order[].class) args.add(new Order[]{new Order("tag",1),new Order("score",-1)});
                else args.add(t.isArray()?keys:Arrays.asList(keys));
                sort.append("tag",1).append("score",-1);
            } else if (op.equals("metaTextScore")) {
                var first=Document.parse("{$match:{$text:{$search:'blue'}}}");
                agg.custom(first);
                stages.add(first);
                args.add(t==String.class?"score":SCORE);
                sort.append("score",new Document("$meta","textScore")).append("_id",1);
            } else {
                if (t==String[].class) args.add(new String[]{"score"});
                else if (t==SFunction[].class) args.add(new SFunction[]{SCORE});
                else args.add(op.endsWith("Lambda")?List.of(SCORE):List.of("score"));
                sort.append("score",op.startsWith("asc")?1:-1);
            }
            Bson spec=(Bson)invoke(m,null,args);
            if (op.equals("metaTextScore"))
                spec=Sorts.orderBy(spec,new Document("_id",1));
            agg.sortSpecification(spec);
            stages.add(new Document("$sort",sort));
        } else {
            var left=Document.parse("{$gt:['$score',1]}");
            var right=Document.parse("{$lt:['$score',4]}");
            Object operand;
            switch(op) {
                case "literal" -> { args.add("$score"); operand="$score"; }
                case "and","or" -> { args.add(new Object[]{left,right}); operand=List.of(left,right); }
                case "not" -> { args.add(left); operand=List.of(left); }
                case "concatArrays" -> {
                    args.add(new List[]{List.of(1),List.of(2)});
                    operand=List.of(List.of(1),List.of(2));
                }
                case "concatArraysExpressions" -> {
                    args.add(new Object[]{"$nums",List.of(9)});
                    operand=List.of("$nums",List.of(9));
                }
                case "concat" -> {
                    var values=List.of("$tag","!");
                    args.add(t.isArray()?values.toArray():values);
                    operand=values;
                }
                case "dateTrunc" -> {
                    args.add(t==String.class?"$changed":DATE);
                    args.add("week");
                    var date=new Document("date","$changed").append("unit","week");
                    if (p.size()>2) {
                        args.addAll(List.of(1,"Monday","UTC"));
                        date.append("binSize",1).append("startOfWeek","Monday").append("timezone","UTC");
                    }
                    operand=date;
                }
                default -> { args.addAll(List.of("$score",2)); operand=List.of("$score",2); }
            }
            var expression=invoke(m,null,args);
            agg.project(new Document("value",expression));
            var nativeExpr=new Document("$"+op.replace("Expressions",""),operand);
            stages.add(new Document("$project",new Document("value",nativeExpr)));
        }
        var result=mapper.list(agg,Document.class);
        var expected=raw.aggregate(stages).into(new ArrayList<>());
        assertEquals(stages,wire("aggregate").get("pipeline"));
        assertEquals(expected,result);
    }
}
