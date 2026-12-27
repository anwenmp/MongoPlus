package com.mongoplus.regression.annotationfixture;

import com.mongoplus.annotation.ID;
import com.mongoplus.annotation.collection.CollectionName;
import com.mongoplus.annotation.transactional.MongoTransactional;

@CollectionName("mp_it_placeholder")
public final class AnnotationScanned implements java.io.Serializable {
    @ID public String id;
    public String tag;
    @MongoTransactional public String getTag() { return tag; }
}
