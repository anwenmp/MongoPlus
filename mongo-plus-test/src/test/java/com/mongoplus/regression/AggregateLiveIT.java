package com.mongoplus.regression;

import com.mongodb.MongoNamespace;
import com.mongodb.client.MongoCollection;
import com.mongodb.client.model.*;
import com.mongodb.client.model.densify.*;
import com.mongodb.client.model.fill.*;
import com.mongoplus.aggregate.*;
import com.mongoplus.aggregate.pipeline.UnwindOption;
import com.mongoplus.annotation.collection.CollectionName;
import com.mongoplus.conditions.Wrapper;
import com.mongoplus.conditions.query.QueryWrapper;
import com.mongoplus.model.Projection;
import com.mongoplus.model.aggregate.Field;
import com.mongoplus.support.SFunction;
import org.bson.Document;
import org.bson.conversions.Bson;
import org.junit.jupiter.api.*;
import java.lang.reflect.Method;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

class AggregateLiveIT extends Live {
    @CollectionName("mp_it_target") public static class Output {}
    static final SFunction<Row,Object> SCORE = Row::getScore, TAG = Row::getTag, NUMS = Row::getNums,
            CHANGED = Row::getChanged, ITEMS = Row::getItems;
    MongoCollection<Document> target, reference;

    @BeforeAll void outputs() throws Exception {
        target = create(name+"_target");
        reference = create(name+"_reference");
        raw.createIndex(Indexes.text("tag"));
        raw.updateMany(new Document(),Document.parse("{$set:{items:{k:1}}}"));
    }

    @TestFactory List<DynamicTest> stages() {
        List<DynamicTest> tests = new ArrayList<>();
        for (Method m : methods(Aggregate.class,"addFields set bucket bucketAuto count custom densify facet fill "
                +"graphLookup group limit lookup match merge metaTextScore out project projectDisplay projectNone "
                +"replaceRoot replaceWith sample setWindowFields skip sort sortAsc sortAscLambda sortByCount "
                +"sortDesc sortDescLambda sortSpecification unionWith unset unsetLambda unwind")) {
            tests.add(test(key(m),m,()->run(m)));
        }
        return tests;
    }

    private void run(Method m) throws Throwable {
        String op = m.getName();
        var agg = new AggregateWrapper();
        List<Document> nativeStages = new ArrayList<>();
        var p = Arrays.asList(m.getParameterTypes());
        List<Object> args = new ArrayList<>();
        boolean bson = p.equals(List.of(Bson.class));
        boolean write = op.equals("out") || op.equals("merge");
        Document stage;
        switch (op) {
            case "sort","sortSpecification","sortAsc","sortDesc","sortAscLambda","sortDescLambda" -> {
                int direction = op.contains("Asc") ? 1 : -1;
                stage = new Document("$sort",new Document("score",direction));
                if (op.equals("sortSpecification")) args.add(stage.get("$sort"));
                else if (bson) args.add(stage);
                else for (var t : p) {
                    if (t==String.class) args.add("score");
                    else if (t==SFunction.class) args.add(SCORE);
                    else if (t==Integer.class) args.add(direction);
                    else if (t==List.class) args.add(op.endsWith("Lambda")?List.of(SCORE):List.of("score"));
                    else if (t==String[].class) args.add(new String[]{"score"});
                    else args.add(new SFunction[]{SCORE});
                }
            }
            case "metaTextScore" -> {
                var text = Document.parse("{$match:{$text:{$search:'blue'}}}");
                agg.custom(text);
                nativeStages.add(text);
                args.add(p.contains(String.class)?"changed":CHANGED);
                stage = Document.parse("{$sort:{changed:{$meta:'textScore'}}}");
            }
            case "sortByCount" -> {
                args.add(p.contains(String.class)?"$tag":TAG);
                stage = new Document("$sortByCount","$tag");
            }
            case "limit","skip" -> {
                if (p.contains(long.class)) args.add(2L); else args.add(2);
                stage = new Document("$"+op,2);
            }
            case "count" -> {
                if (!p.isEmpty()) args.add(p.contains(String.class)?"changed":CHANGED);
                stage = new Document("$count",p.isEmpty()?"count":"changed");
            }
            case "match" -> {
                stage = Document.parse("{$match:{score:{$gt:2}}}");
                if (bson) args.add(stage.get("$match"));
                else if (p.contains(Wrapper.class)) args.add(new QueryWrapper<Row>().gt(SCORE,2));
                else args.add((SFunction<QueryWrapper<?>,QueryWrapper<?>>)q->q.gt("score",2));
            }
            case "custom" -> {
                stage = Document.parse("{$project:{tag:1,twice:{$multiply:['$score',2]}}}");
                args.add(stage);
            }
            case "project","projectDisplay","projectNone" -> {
                var spec = new Document("score",op.equals("projectNone")?0:1);
                if (p.contains(boolean.class)) spec.put("_id",0);
                for (var t:p) {
                    if (t==boolean.class) args.add(false);
                    else if (t==String[].class) args.add(new String[]{"score"});
                    else if (t==SFunction[].class) args.add(new SFunction[]{SCORE});
                    else if (t==Projection[].class) args.add(new Projection[]{Projection.display(SCORE)});
                    else if (t==Collection.class) args.add(List.of(Projection.display(SCORE)));
                    else args.add(spec);
                }
                stage = new Document("$project",spec);
            }
            case "unset","unsetLambda" -> {
                stage = new Document("$unset","tag");
                if (bson) args.add(stage);
                else if (p.contains(List.class)) args.add(op.endsWith("Lambda")?List.of(TAG):List.of("tag"));
                else if (p.contains(String[].class)) args.add(new String[]{"tag"});
                else args.add(new SFunction[]{TAG});
            }
            case "set","addFields" -> {
                var spec = new Document("changed","$tag");
                if (bson) args.add(spec);
                else if (p.contains(Collection.class)) {
                    args.add(p.contains(String.class)?"nums":NUMS);
                    args.add(List.of(9));
                    spec = Document.parse("{nums:{$concatArrays:['$nums',[9]]}}");
                } else if (p.contains(Field[].class)) args.add(new Field[]{Field.of("changed","$tag")});
                else if (p.contains(List.class)) args.add(List.of(Field.of("changed","$tag")));
                else if (p.contains(SFunction[].class)) {
                    args.add("$tag");
                    args.add(new SFunction[]{CHANGED});
                } else {
                    args.add(p.get(0)==String.class?"changed":CHANGED);
                    args.add("$tag");
                }
                stage = new Document("$"+op,spec);
            }
            case "bucket","bucketAuto" -> {
                boolean auto = op.equals("bucketAuto");
                var spec = new Document("groupBy","$score");
                if (auto) spec.put("buckets",2); else spec.put("boundaries",List.of(1,3,5));
                if (bson) args.add(spec);
                else {
                    args.add(p.contains(SFunction.class)?SCORE:"$score");
                    args.add(auto ? 2 : List.of(1,3,5));
                    if (p.size()==3) args.add(auto?new BucketAutoOptions():new BucketOptions());
                }
                stage = new Document("$"+op,spec);
            }
            case "group" -> {
                var spec = new Document("_id","$tag");
                if (p.size()>1 || bson) spec.put("total",new Document("$sum","$score"));
                stage = new Document("$group",spec);
                if (bson) args.add(stage);
                else {
                    args.add(p.contains(SFunction.class)?TAG:"$tag");
                    var total = Accumulators.sum("total","$score");
                    if (p.size()>1) args.add(p.contains(List.class)?List.of(total):new BsonField[]{total});
                }
            }
            case "unwind" -> {
                stage = new Document("$unwind",p.size()==1?"$nums":Document.parse("{path:'$nums',includeArrayIndex:'idx'}"));
                if (bson) args.add(stage);
                else {
                    args.add(p.contains(SFunction.class)?NUMS:"$nums");
                    if (p.size()>1) args.add(new UnwindOption().includeArrayIndex("idx"));
                }
            }
            case "replaceRoot","replaceWith" -> {
                Object expr = p.contains(Document.class) ? new Document("n","$score") : "$items";
                stage = op.equals("replaceRoot") ? new Document("$replaceRoot",new Document("newRoot",expr))
                        : new Document("$replaceWith",expr);
                args.add(bson ? stage : p.contains(SFunction.class) ? ITEMS : expr);
            }
            case "facet" -> {
                var count = new Document("$count","n");
                stage = new Document("$facet",new Document("summary",List.of(count)));
                var facet = new Facet("summary",count);
                if (bson) args.add(stage);
                else if (p.size()==1) args.add(p.contains(List.class)?List.of(facet):new Facet[]{facet});
                else {
                    args.add("summary");
                    args.add(p.contains(List.class)?List.of(count):p.contains(Aggregate.class)?
                            new AggregateWrapper().count("n"):new Bson[]{count});
                }
            }
            case "lookup","graphLookup" -> {
                boolean graph = op.equals("graphLookup");
                var spec = new Document("from",name).append("as","changed");
                if (graph) spec.append("startWith","$score").append("connectFromField","score").append("connectToField","score");
                else if (p.contains(Aggregate.class)) {
                    spec.append("pipeline",List.of(new Document("$limit",1)));
                    if (p.contains(List.class)) spec.append("let",new Document("n","$score"));
                } else spec.append("localField","score").append("foreignField","score");
                stage = new Document("$"+op,spec);
                if (bson) args.add(stage);
                else for (int i=0;i<p.size();i++) {
                    var t = p.get(i);
                    if (i==0) args.add(t==String.class?name:Row.class);
                    else if (t==Aggregate.class) args.add(new AggregateWrapper().limit(1));
                    else if (t==List.class) args.add(List.of(new Variable<>("n","$score")));
                    else if (t==GraphLookupOptions.class) args.add(new GraphLookupOptions());
                    else if (i==(p.contains(GraphLookupOptions.class)?p.size()-2:p.size()-1))
                        args.add(t==String.class?"changed":CHANGED);
                    else args.add(t==SFunction.class?SCORE:graph && i==1?"$score":"score");
                }
            }
            case "unionWith" -> {
                var limit = new Document("$limit",1);
                stage = new Document("$unionWith",new Document("coll",name)
                        .append("pipeline",p.size()==1?List.of():List.of(limit)));
                if (bson) args.add(stage);
                else {
                    args.add(p.contains(Class.class)?Row.class:name);
                    if (p.size()>1) args.add(p.contains(List.class)?List.of(limit):new AggregateWrapper().limit(1));
                }
            }
            case "sample" -> {
                stage = Document.parse("{$sample:{size:4}}");
                args.add(bson?stage:4);
            }
            case "setWindowFields" -> {
                stage = Document.parse("{$setWindowFields:{partitionBy:'$tag',sortBy:{score:1},output:{pos:{$documentNumber:{}}}}}");
                if (bson) args.add(stage);
                else {
                    args.add("$tag");
                    args.add(new Document("score",1));
                    var pos = WindowOutputFields.documentNumber("pos");
                    if (p.size()==3) args.add(List.of(pos));
                    else { args.add(pos); args.add(new WindowOutputField[0]); }
                }
            }
            case "fill" -> {
                stage = Document.parse("{$fill:{output:{missing:{value:7}}}}");
                if (bson) args.add(stage);
                else {
                    args.add(FillOptions.fillOptions());
                    var output = FillOutputField.value("missing",7);
                    if (p.size()==2) args.add(List.of(output));
                    else { args.add(output); args.add(new FillOutputField[0]); }
                }
            }
            case "densify" -> {
                stage = Document.parse("{$densify:{field:'score',range:{step:1,bounds:[1,6]}}}");
                if (bson) args.add(stage);
                else {
                    args.add(p.contains(String.class)?"score":SCORE);
                    args.add(DensifyRange.rangeWithStep(1,6,1));
                    if (p.size()==3) args.add(DensifyOptions.densifyOptions());
                }
            }
            case "out","merge" -> {
                String out = target.getNamespace().getCollectionName();
                target.deleteMany(new Document());
                reference.deleteMany(new Document());
                reset();
                stage = new Document("$"+op,out);
                if (bson) args.add(stage);
                else if (p.contains(Class.class)) args.add(Output.class);
                else if (p.contains(MongoNamespace.class)) args.add(target.getNamespace());
                else {
                    if (p.size()==2 && op.equals("out")) args.add(db.getName());
                    args.add(out);
                }
                if (p.contains(MergeOptions.class)) args.add(new MergeOptions());
            }
            default -> throw new AssertionError(op);
        }
        invoke(m,agg,args);
        if (write) {
            var output = agg.getAggregateCondition().toBsonDocument();
            var value = output.get("$"+op);
            if (op.equals("merge") && value.isDocument()) value = value.asDocument().get("into");
            String dest = target.getNamespace().getCollectionName();
            if (value.isString()) assertEquals(dest,value.asString().getValue());
            else {
                assertEquals(dest,value.asDocument().getString("coll").getValue());
                assertEquals(db.getName(),value.asDocument().getString("db").getValue());
            }
        }
        var actual = mapper.list(agg,Document.class);
        var wire = wire("aggregate").getList("pipeline",Document.class);
        if (write) {
            assertTrue(actual.isEmpty());
            assertEquals(1,wire.size());
            assertTrue(wire.get(0).containsKey("$"+op));
            raw.aggregate(List.of(new Document("$"+op,reference.getNamespace().getCollectionName()))).toCollection();
            var sort = new Document("_id",1);
            assertEquals(data().size(),target.countDocuments());
            assertEquals(reference.find().sort(sort).into(new ArrayList<>()),target.find().sort(sort).into(new ArrayList<>()));
            return;
        }
        nativeStages.add(stage);
        var expected = raw.aggregate(nativeStages).into(new ArrayList<>());
        assertEquals(nativeStages,wire);
        if (Set.of("group","sample","sortByCount","metaTextScore").contains(op)) {
            var order = Comparator.comparing((Document d)->d.toJson());
            expected.sort(order);
            actual.sort(order);
        }
        assertEquals(expected,actual);
    }
}
