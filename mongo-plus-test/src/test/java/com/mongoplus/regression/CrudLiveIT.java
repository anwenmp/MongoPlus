package com.mongoplus.regression;

import com.mongodb.client.model.*;
import com.mongoplus.conditions.Wrapper;
import com.mongoplus.conditions.query.QueryWrapper;
import com.mongoplus.conditions.update.*;
import com.mongoplus.mapper.*;
import com.mongoplus.support.SFunction;
import org.bson.Document;
import org.bson.conversions.Bson;
import org.junit.jupiter.api.*;
import java.io.Serializable;
import java.lang.reflect.Method;
import java.util.*;
import java.util.function.Consumer;
import static org.junit.jupiter.api.Assertions.*;

class CrudLiveIT extends Mutation {
    @TestFactory List<DynamicTest> writes() {
        List<DynamicTest> tests = new ArrayList<>();
        for (var api : List.of(MongoMapper.class,BaseMapper.class)) {
            for (var m : methods(api, "save saveBatch saveOrUpdate saveOrUpdateBatch saveOrUpdateWrapper "
                    + "saveOrUpdateBatchWrapper update updateOne updateById updateBatchByIds updateByColumn "
                    + "remove removeOne removeById removeByColumn removeBatchByIds bulkWrite "
                    + "replace findOneAndReplace findOneAndRemove")) {
                tests.add(test(key(m),m,()->run(m)));
            }
        }
        return tests;
    }

    static Row row(String id,int score) {
        Row row = new Row();
        row.id = id;
        row.score = score;
        row.tag = "changed";
        row.nums = List.of(8,9);
        return row;
    }

    void run(Method m) throws Throwable {
        prepare(data());
        Class<?> owner = m.getDeclaringClass();
        String op = m.getName();
        boolean insert = op.equals("save") || op.equals("saveBatch");
        boolean delete = op.startsWith("remove") || op.equals("findOneAndRemove");
        boolean column = op.equals("updateByColumn");
        boolean batch = op.contains("Batch") && !op.endsWith("Wrapper");
        boolean replace = op.equals("replace") || op.equals("findOneAndReplace");
        var row = row(insert ? "r5" : "r2", column ? 2 : 20);
        var other = row(insert ? "r6" : "r4",40);
        var filter = new Document("_id","r2");
        var change = new Document("$set",new Document("score",20));
        List<Object> args = new ArrayList<>();
        var types = Arrays.asList(m.getParameterTypes());
        if (owner == SuperMapper.class && types.get(0)==String.class) args.add(db.getName());
        if (owner == Mapper.class || !args.isEmpty()) args.add(name);
        boolean firstBson = true;
        for (Class<?> t : types.subList(args.size(),types.size())) {
            if (t == Object.class) args.add(op.equals("removeByColumn")?2:row);
            else if (t == UpdateChainWrapper.class) {
                var u = new UpdateWrapper<Row>().eq("_id","r2");
                if (!delete) u.set(Row::getScore,20);
                args.add(u);
            } else if (t == Wrapper.class) args.add(new QueryWrapper<Row>().eq("_id","r2"));
            else if (t == Class.class) args.add(Row.class);
            else if (t == Collection.class) args.add(delete ? List.of("r2","r4") :
                    batch ? List.of(row,other) : List.of(row));
            else if (t == List.class) args.add(List.of(new UpdateOneModel<Document>(filter,change)));
            else if (t == boolean.class) args.add(true);
            else if (t == Serializable.class) args.add("r2");
            else if (t == String.class) args.add("score");
            else if (t == SFunction.class) args.add((SFunction<Row,Object>)Row::getScore);
            else if (t == Bson.class) {
                args.add(firstBson ? filter : change);
                firstBson = false;
            } else if (t == Consumer.class)
                args.add((Consumer<FindOneAndDeleteOptions>)o->o.sort(new Document("score",1)));
            else if (t.getPackageName().equals("com.mongodb.client.model")) args.add(t.getConstructor().newInstance());
            else fail("Unmapped parameter "+t);
        }
        Object result = invoke(m,owner == MongoMapper.class ? mapper : base,args);
        wire(op.startsWith("findOne") ? "findAndModify" : insert ? "insert" : delete ? "delete" : "update");
        if (op.startsWith("findOne")) assertEquals(data().get(1), ReadLiveIT.document(result));
        else if (result instanceof Number n) assertEquals(1,n.intValue());
        else assertEquals(true,result);
        if (insert) {
            control.insertOne(ReadLiveIT.document(row("r5",20)));
            if (batch) control.insertOne(ReadLiveIT.document(row("r6",40)));
        } else if (delete) {
            control.deleteOne(filter);
            if (batch) control.deleteOne(new Document("_id","r4"));
        } else if (replace) {
            control.replaceOne(filter,ReadLiveIT.document(row("r2",20)));
        } else if (types.contains(Bson.class) || types.contains(UpdateChainWrapper.class) || op.equals("bulkWrite")) {
            control.updateOne(filter,change);
        } else {
            control.updateOne(filter,patch(column?2:20));
            if (batch) control.updateOne(new Document("_id","r4"),patch(40));
        }
        compare();
    }

    static Document patch(int score) {
        return new Document("$set",new Document("score",score).append("tag","changed").append("nums",List.of(8,9)));
    }
}
