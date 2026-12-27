package com.mongoplus.regression.containerextrascan;

import com.mongoplus.annotation.ID;
import com.mongoplus.annotation.collection.CollectionName;
import com.mongoplus.annotation.collection.TimeSeries;
import com.mongoplus.annotation.index.MongoIndex;
import java.util.Date;

public final class ContainerExtraFixtures {
    @CollectionName("mp_it_placeholder")
    public static class Indexed {
        @ID public String id;
        @MongoIndex(name="mp_it_score") public Integer score;
    }

    @CollectionName("mp_it_placeholder")
    @TimeSeries(timeField="measured")
    public static class Metric {
        @ID public String id;
        public Date measured;
    }
}
