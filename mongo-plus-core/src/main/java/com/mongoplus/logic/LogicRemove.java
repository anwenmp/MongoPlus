package com.mongoplus.logic;

import com.mongodb.BasicDBObject;
import com.mongodb.client.MongoCollection;
import com.mongodb.client.model.DeleteOptions;
import com.mongodb.client.model.UpdateOptions;
import com.mongodb.client.result.DeleteResult;
import com.mongodb.client.result.UpdateResult;
import com.mongoplus.enums.ExecuteMethodEnum;
import com.mongoplus.enums.SpecialConditionEnum;
import com.mongoplus.execute.Execute;
import com.mongoplus.interceptor.Invocation;
import com.mongoplus.manager.LogicManager;
import com.mongoplus.model.LogicDeleteResult;
import com.mongoplus.model.MutablePair;
import org.bson.Document;
import org.bson.conversions.Bson;

import java.util.Collections;
import java.util.Objects;

/**
 * @author anwen
 */
public class LogicRemove {

    /**
     * 执行逻辑删除
     * @param invocation invocation
     * @return {@link DeleteResult}
     * @author anwen
     */
    public static Object logic(Invocation invocation,MongoCollection<Document> collection) throws Throwable {
        Object[] args = invocation.getArgs();
        Object target = invocation.getTarget();
        if (LogicManager.isIgnoreLogic()) {
            return invocation.proceed();
        }
        Class<?> clazz = LogicDeleteHandler.getBeanClass(collection);
        if (Objects.isNull(clazz)) {
            return invocation.proceed();
        }
        LogicDeleteResult result = LogicDeleteHandler.mapper().get(clazz);
        if (Objects.isNull(result)) {
            return invocation.proceed();
        }
        Execute execute = (Execute) target;
        Document updateBasic = new Document(result.getColumn(), result.getLogicDeleteValue());
        BasicDBObject update = new BasicDBObject(SpecialConditionEnum.SET.getCondition(), updateBasic);
        MutablePair<Bson, Bson> pair = new MutablePair<>((Bson) args[0], update);
        UpdateOptions options = updateOptions((DeleteOptions) args[1]);
        UpdateResult updateResult = invocation.getExecuteMethod() == ExecuteMethodEnum.REMOVE_ONE
                ? execute.executeUpdateOne(pair, options, collection)
                : execute.executeUpdate(Collections.singletonList(pair), options, collection);
        return new DeleteResult() {
            @Override
            public boolean wasAcknowledged() {
                return updateResult.wasAcknowledged();
            }

            @Override
            public long getDeletedCount() {
                return updateResult.getModifiedCount();
            }
        };
    }

    private static UpdateOptions updateOptions(DeleteOptions options) {
        if (options == null) {
            return null;
        }
        UpdateOptions update = new UpdateOptions().collation(options.getCollation())
                .hint(options.getHint()).hintString(options.getHintString());
        try {
            if (options.getComment() != null) {
                update.comment(options.getComment());
            }
            if (options.getLet() != null) {
                update.let(options.getLet());
            }
        } catch (NoSuchMethodError ignored) {
            // Older MongoDB drivers do not expose comment or let on DeleteOptions.
        }
        return update;
    }

}
