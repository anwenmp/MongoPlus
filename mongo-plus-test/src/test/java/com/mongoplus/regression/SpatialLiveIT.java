package com.mongoplus.regression;

import com.mongodb.BasicDBObject;
import com.mongodb.MongoCommandException;
import com.mongodb.client.model.geojson.*;
import com.mongoplus.bson.MongoPlusBasicDBObject;
import com.mongoplus.conditions.query.QueryWrapper;
import com.mongoplus.options.TextSearchOptions;
import com.mongoplus.support.SFunction;
import org.bson.Document;
import org.bson.conversions.Bson;
import org.junit.jupiter.api.*;
import java.lang.reflect.Method;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

class SpatialLiveIT extends Live {
    @Override void seed() {
        var rows = data();
        for (var d : rows) {
            List<Double> point = List.of(d.getInteger("score").doubleValue(),1.0);
            d.put("loc",new Document("type","Point").append("coordinates",point));
            d.put("xy",point);
        }
        raw.insertMany(rows);
        raw.createIndex(new Document("loc","2dsphere"));
        raw.createIndex(new Document("xy","2d"));
        raw.createIndex(new Document("tag","text"));
    }

    @TestFactory List<DynamicTest> filters() {
        List<DynamicTest> tests = new ArrayList<>();
        for (var m : methods(QueryWrapper.class,"geoWithin geoIntersects geoWithinBox geoWithinCenter "
                +"geoWithinCenterSphere geoWithinPolygon near nearSphere text where custom")) {
            tests.add(test(key(m),m,()->run(m)));
        }
        return tests;
    }

    void run(Method method) throws Throwable {
        String op = method.getName();
        var p = Arrays.asList(method.getParameterTypes());
        List<Object> args = new ArrayList<>();
        if (p.get(0)==boolean.class) args.add(true);
        Document filter = new Document();
        var q = new QueryWrapper<Row>();
        if (op.equals("custom")) {
            filter.append("score",2);
            var basic = new BasicDBObject("score",2);
            SFunction<MongoPlusBasicDBObject,MongoPlusBasicDBObject> f = d->{ d.put("score",2); return d; };
            Class<?> t = p.get(0);
            if (t==SFunction.class) args.add(f);
            else if (t==MongoPlusBasicDBObject.class) args.add(f.apply(new MongoPlusBasicDBObject()));
            else if (t==Bson.class) args.add(filter);
            else args.add(t==List.class ? List.of(basic) : basic);
        } else if (op.equals("text")) {
            args.add("blue");
            if (p.contains(TextSearchOptions.class)) args.add(new TextSearchOptions().caseSensitive(true));
            var spec = new Document("$search","blue");
            if (args.get(args.size()-1) instanceof TextSearchOptions) spec.put("$caseSensitive",true);
            filter.put("$text",spec);
        } else if (op.equals("where")) {
            String js = "this.score === 2";
            args.add(js);
            filter.put("$where",js);
            try { assertNotNull(raw.find(filter).first()); }
            catch (MongoCommandException ex) {
                if (!Set.of(13,8000,31264,4660800).contains(ex.getCode())) throw ex;
                Assumptions.abort("NOT_RUN $where disabled code "+ex.getCode());
            }
            reset();
        } else {
            boolean geojson = p.contains(Geometry.class) || p.contains(Point.class) || p.contains(Bson.class);
            String field = geojson?"loc":"xy";
            SFunction<Row,Object> getter = geojson ? Row::getLoc : Row::getXy;
            args.add(p.contains(String.class)?field:getter);
            var polygon = List.of(List.of(0.0,0.0),List.of(2.5,0.0),List.of(2.5,2.0),List.of(0.0,2.0),List.of(0.0,0.0));
            Document shape = new Document();
            switch (op) {
                case "near","nearSphere" -> {
                    double limit = geojson ? 180000.0 : op.equals("near") ? 1.5 : 0.026;
                    if (geojson) {
                        var point = Document.parse("{type:'Point',coordinates:[1.0,1.0]}");
                        args.add(p.contains(Bson.class)?point:new Point(new Position(1.0,1.0)));
                        shape.put("$"+op,new Document("$geometry",point).append("$maxDistance",limit));
                    } else {
                        args.addAll(List.of(1.0,1.0));
                        shape.put("$"+op,List.of(1.0,1.0));
                        shape.put("$maxDistance",limit);
                    }
                    args.add(limit);
                    args.add(null);
                    filter.put(field,shape);
                }
                case "geoWithin","geoIntersects" -> {
                    var geo = new Document("type","Polygon").append("coordinates",List.of(polygon));
                    args.add(p.contains(Bson.class)?geo:new Polygon(polygon.stream()
                            .map(pt->new Position(pt.get(0),pt.get(1))).toList()));
                    filter.put(field,new Document("$"+op,new Document("$geometry",geo)));
                }
                case "geoWithinBox" -> {
                    args.addAll(List.of(0.0,0.0,2.5,2.0));
                    filter = Document.parse("{xy:{$geoWithin:{$box:[[0,0],[2.5,2]]}}}");
                }
                case "geoWithinPolygon" -> {
                    args.add(polygon);
                    filter.put(field,new Document("$geoWithin",new Document("$polygon",polygon)));
                }
                default -> {
                    boolean sphere = op.endsWith("Sphere");
                    double radius = sphere?0.026:1.5;
                    args.addAll(List.of(1.0,1.0,radius));
                    filter.put(field,new Document("$geoWithin",new Document(sphere?"$centerSphere":"$center",
                            List.of(List.of(1.0,1.0),radius))));
                }
            }
        }
        invoke(method,q,args);
        if (op.equals("custom")) cover(api(com.mongoplus.conditions.interfaces.query.QueryCondition.class,
                "custom",method.getParameterTypes()));
        var actual = mapper.list(q,Document.class);
        assertFalse(wire("find").get("filter",Document.class).isEmpty());
        var expected = raw.find(filter).into(new ArrayList<>());
        if (!op.startsWith("near")) {
            var order = Comparator.comparing((Document d)->d.getString("_id"));
            expected.sort(order);
            actual.sort(order);
        }
        assertFalse(expected.isEmpty());
        assertTrue(expected.size()<4);
        assertEquals(expected,actual);
    }
}
