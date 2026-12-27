package com.mongoplus.regression;

import com.mongodb.BasicDBObject;
import com.mongodb.MongoCommandException;
import com.mongodb.client.model.TextSearchOptions;
import com.mongodb.client.model.geojson.*;
import com.mongoplus.aggregate.pipeline.Projections;
import com.mongoplus.conditions.Wrapper;
import com.mongoplus.conditions.query.QueryWrapper;
import com.mongoplus.support.SFunction;
import com.mongoplus.toolkit.Filters;
import org.bson.*;
import org.bson.conversions.Bson;
import org.junit.jupiter.api.*;
import java.lang.reflect.*;
import java.util.*;
import java.util.regex.Pattern;
import static org.junit.jupiter.api.Assertions.*;

class BsonLiveIT extends Live {
    private BsonDocument sentFilter;
    @Override public void commandStarted(com.mongoplus.model.command.CommandStarted event) {
        super.commandStarted(event);
        var doc=event.getCommandStartedEvent().getCommand();
        if(doc.containsKey("find")) {
            var extended=org.bson.json.JsonWriterSettings.builder().outputMode(org.bson.json.JsonMode.EXTENDED).build();
            sentFilter=BsonDocument.parse(doc.getDocument("filter",new BsonDocument()).toJson(extended));
        }
    }

    @Override void seed() {
        var rows = data();
        for (var d:rows) {
            var point = List.of(d.getInteger("score").doubleValue(),1.0);
            d.append("loc",new Document("type","Point").append("coordinates",point)).append("xy",point)
                    .append("items",List.of(new Document("x",1),new Document("x",d.get("score"))));
        }
        raw.insertMany(rows);
        raw.createIndex(new Document("loc","2dsphere"));
        raw.createIndex(new Document("xy","2d"));
        raw.createIndex(new Document("tag","text"));
    }

    @TestFactory List<DynamicTest> helpers() {
        List<DynamicTest> tests = new ArrayList<>();
        for (var m:Filters.class.getDeclaredMethods())
            if (Modifier.isStatic(m.getModifiers()) && Modifier.isPublic(m.getModifiers()) && !m.isSynthetic())
                tests.add(test(key(m),m,()->filter(m)));
        for (var m:methods(Projections.class,"computed include includeLambda exclude excludeLambda excludeId "
                +"elemMatch meta metaTextScore slice fields"))
            tests.add(test(key(m),m,()->project(m)));
        var custom=api(com.mongoplus.conditions.interfaces.query.QueryCondition.class,"custom",Bson.class);
        tests.add(test("literalLong",custom,()->{
            var expr=new Document("$expr",new Document("$eq",List.of(new Document("$type",2L),"long")));
            var expected=raw.find(expr).into(new ArrayList<>());
            assertEquals(4,expected.size());
            var found=mapper.list(new QueryWrapper<Row>().custom((Bson)expr),Document.class);
            assertEquals(expected,found);
            assertEquals(expr.toBsonDocument(),sentFilter);
        }));
        return tests;
    }

    void filter(Method m) throws Throwable {
        String op=m.getName();
        var p=Arrays.asList(m.getParameterTypes());
        var args=new ArrayList<Object>();
        var polygon=List.of(List.of(0.0,0.0),List.of(2.5,0.0),List.of(2.5,2.0),List.of(0.0,2.0),List.of(0.0,0.0));
        var a=new Document("score",2);
        var b=new Document("tag","blue");
        switch(op) {
            case "empty" -> {}
            case "eq" -> { if (p.size()==1) args.add("r2"); else args.addAll(List.of("score",2)); }
            case "ne","gt","gte","lt","lte" -> args.addAll(List.of("score",2));
            case "exists" -> { args.add("score"); if (p.size()==2) args.add(true); }
            case "type" -> { args.add("score"); args.add(p.contains(BsonType.class)?BsonType.INT32:"int"); }
            case "in","nin","all" -> {
                args.add(op.equals("all")?"nums":"score");
                args.add(p.get(1).isArray()?new Object[]{2,3}:List.of(2,3));
            }
            case "and","or","nor","fields" -> args.add(p.get(0).isArray()?new Bson[]{a,b}:List.of(a,b));
            case "not" -> args.add(new Document("score",new Document("$gt",2)));
            case "mod" -> args.addAll(List.of("score",2L,1L));
            case "regex" -> {
                args.add("tag");
                args.add(p.contains(Pattern.class)?Pattern.compile("^bl"):"^bl");
                if (p.size()==3) args.add("i");
            }
            case "text" -> { args.add("blue"); if (p.size()==2) args.add(new TextSearchOptions().caseSensitive(true)); }
            case "where" -> args.add("this.score === 2");
            case "expr" -> args.add(Document.parse("{$eq:['$score',2]}"));
            case "size" -> args.addAll(List.of("nums",2));
            case "elemMatch" -> args.addAll(List.of("items",new Document("x",2)));
            case "bitsAllSet","bitsAllClear","bitsAnySet","bitsAnyClear" -> args.addAll(List.of("score",3L));
            case "geoWithin","geoIntersects" -> {
                args.add("loc");
                args.add(p.contains(Bson.class)?new Document("type","Polygon").append("coordinates",List.of(polygon)):
                        new Polygon(polygon.stream().map(pt->new Position(pt.get(0),pt.get(1))).toList()));
            }
            case "geoWithinBox" -> args.addAll(List.of("xy",0.0,0.0,2.5,2.0));
            case "geoWithinCenter" -> args.addAll(List.of("xy",1.0,1.0,1.5));
            case "geoWithinCenterSphere" -> args.addAll(List.of("xy",1.0,1.0,0.026));
            case "geoWithinPolygon" -> args.addAll(List.of("xy",polygon));
            case "near","nearSphere" -> {
                if (p.contains(double.class)) args.addAll(List.of("xy",1.0,1.0,op.equals("near")?1.5:0.026));
                else {
                    args.add("loc");
                    args.add(p.contains(Bson.class)?Document.parse("{type:'Point',coordinates:[1.0,1.0]}"):
                            new Point(new Position(1.0,1.0)));
                    args.add(180000.0);
                }
                args.add(null);
            }
            case "jsonSchema" -> args.add(Document.parse("{required:['score'],properties:{score:{minimum:3}}}"));
            default -> throw new AssertionError(op);
        }
        Bson nativeFilter;
        if (op.equals("fields")) nativeFilter = new Document(a).append("tag","blue");
        else if (op.equals("empty")) nativeFilter = new Document();
        else nativeFilter=(Bson)com.mongodb.client.model.Filters.class.getMethod(op,m.getParameterTypes()).invoke(null,args.toArray());
        List<Document> expected;
        try { expected=raw.find(nativeFilter).into(new ArrayList<>()); }
        catch (MongoCommandException e) {
            if (!op.equals("where") || !Set.of(13,8000,31264,4660800).contains(e.getCode())) throw e;
            Assumptions.abort("NOT_RUN $where disabled");
            return;
        }
        Bson condition=(Bson)invoke(m,null,args);
        var query=new QueryWrapper<Row>().custom(condition);
        var actual=mapper.list(query,Document.class);
        assertEquals(2,commands.size());
        assertEquals(name,commands.get(1).get("find"));
        if (!op.startsWith("near")) {
            var byId=Comparator.comparing((Document d)->d.getString("_id"));
            expected.sort(byId);
            actual.sort(byId);
        }
        assertEquals(expected,actual);
        if (Modifier.isPublic(condition.getClass().getModifiers()) && condition.getClass().getDeclaringClass()==Filters.class) {
            var encoded=condition.toBsonDocument(Document.class,raw.getCodecRegistry());
            assertEquals(encoded,sentFilter);
            assertEquals(nativeFilter.toBsonDocument(Document.class,raw.getCodecRegistry()),sentFilter);
            cover(api(condition.getClass(),"toBsonDocument",Class.class,org.bson.codecs.configuration.CodecRegistry.class));
        }
        if (condition instanceof Filters.MPBson mp && Set.of("eq","in","nin","all").contains(op)) {
            var compact=mp.getBasicDBObject();
            var decoded=raw.find(compact).sort(new Document("_id",1)).into(new ArrayList<>());
            assertEquals(expected,decoded);
            assertEquals(nativeFilter.toBsonDocument(),compact.toBsonDocument());
            cover(api(Filters.MPBson.class,"getBasicDBObject"));
            cover(api(condition.getClass(),"getBasicDBObject"));
        }
        cover(api(com.mongoplus.conditions.interfaces.query.QueryCondition.class,"custom",Bson.class));
    }

    void project(Method m) throws Throwable {
        String op=m.getName();
        var p=Arrays.asList(m.getParameterTypes());
        var args=new ArrayList<Object>();
        Document filter=new Document();
        Document projection=new Document();
        SFunction<Row,Object> score=Row::getScore, nums=Row::getNums, items=Row::getItems;
        switch(op) {
            case "computed" -> {
                args.add(p.contains(String.class)?"score":score);
                args.add("$tag");
                projection.append("score","$tag");
            }
            case "fields" -> {
                var cols = new Bson[]{new Document("score",1),new Document("tag",1)};
                args.add(p.contains(List.class)?Arrays.asList(cols):cols);
                projection.append("score",1).append("tag",1);
            }
            case "include","exclude","includeLambda","excludeLambda" -> {
                if (p.contains(List.class)) args.add(op.endsWith("Lambda")?List.of(score):List.of("score"));
                else args.add(p.contains(String[].class)?new String[]{"score"}:new SFunction[]{score});
                projection.append("score",op.startsWith("include")?1:0);
            }
            case "excludeId" -> projection.append("_id",0);
            case "elemMatch" -> {
                args.add(p.get(0)==String.class?"items":items);
                if (p.size()==1) {
                    filter.append("items.x",2);
                    projection.append("items.$",1);
                } else {
                    args.add(p.contains(Wrapper.class)?new QueryWrapper<>().eq("x",2):new Document("x",2));
                    projection.append("items",p.contains(Wrapper.class) ? Document.parse("{$elemMatch:{x:{$eq:2}}}") :
                            Document.parse("{$elemMatch:{x:2}}"));
                }
            }
            case "slice" -> {
                args.add(p.contains(String.class)?"nums":nums);
                args.add(1);
                if (p.size()==3) args.add(1);
                projection.append("nums",new Document("$slice",p.size()==3?List.of(1,1):1));
            }
            case "meta","metaTextScore" -> {
                filter.append("$text",new Document("$search","blue"));
                args.add(p.get(0)==String.class?"score":score);
                if (p.size()==2) args.add(p.get(1)==String.class?"textScore":(SFunction<Meta,Object>)Meta::getTextScore);
                projection.append("score",new Document("$meta","textScore"));
            }
            default -> throw new AssertionError(op);
        }
        var bson=(Bson)invoke(m,null,args);
        var actual=base.getExecute().executeQuery(filter,BasicDBObject.parse(bson.toBsonDocument().toJson()),
                new BasicDBObject("_id",1),Document.class,raw).into(new ArrayList<>());
        var expected=raw.find(filter).projection(projection).sort(new Document("_id",1)).into(new ArrayList<>());
        assertEquals(expected,actual);
        assertEquals(projection,wire("find").get("projection"));
    }

    public static class Meta {
        @com.mongoplus.annotation.collection.CollectionField("textScore")
        public String textScore;
        public String getTextScore() { return textScore; }
    }
}
