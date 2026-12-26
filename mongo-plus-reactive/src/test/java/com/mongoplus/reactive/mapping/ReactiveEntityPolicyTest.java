package com.mongoplus.reactive.mapping;

import com.mongoplus.annotation.ID;
import com.mongoplus.annotation.collection.CollectionField;
import com.mongoplus.annotation.collection.CollectionLogic;
import com.mongoplus.annotation.collection.Version;
import com.mongoplus.annotation.logice.IgnoreLogic;
import com.mongoplus.enums.LogicDataType;
import com.mongoplus.model.LogicDeleteResult;
import org.bson.Document;
import org.junit.Test;

import java.util.Arrays;

import static org.junit.Assert.*;

public class ReactiveEntityPolicyTest {
    private final ReactiveEntityMapper mapper = new ReactiveEntityMapper();

    private ReactiveEntityPolicy policy(Class<?> type) {
        return new ReactiveEntityPolicy(type, mapper);
    }

    @Test
    public void appliesTypedDefaultsAndDelaysVersionMutation() {
        Record record = new Record();
        ReactiveEntityPolicy policy = policy(Record.class);
        assertEquals("revision", policy.getVersionField());
        assertEquals("is_deleted", policy.getLogic().getColumn());
        assertEquals(Boolean.TRUE, policy.getLogic().getLogicDeleteValue());
        Document document = mapper.writeForInsert(record);
        policy.prepareInsert(record, document);
        assertEquals(new Document("revision", 0L).append("is_deleted", false), document);
        assertEquals(Boolean.FALSE, record.deleted);
        assertEquals(Long.valueOf(0L), record.version);
        Number next = policy.nextVersion(record);
        assertEquals(1L, next);
        assertEquals(Long.valueOf(0L), record.version);
        policy.setVersion(record, next);
        assertEquals(Long.valueOf(1L), record.version);
    }

    @Test
    public void preservesExplicitValuesAndHonorsOverrideAndIgnore() {
        Record record = new Record();
        record.version = 17L;
        record.deleted = true;
        Document document = mapper.write(record);
        policy(Record.class).prepareInsert(record, document);
        assertEquals(new Document("revision", 17L).append("is_deleted", true), document);
        LogicDeleteResult custom = policy(Custom.class).getLogic();
        assertEquals("ACTIVE", custom.getLogicNotDeleteValue());
        assertEquals("DELETED", custom.getLogicDeleteValue());
        assertNull(policy(Ignored.class).getLogic());
        assertEquals(0, policy(Count.class).getLogic().getLogicNotDeleteValue());
        assertEquals(1L, policy(LongDeleted.class).getLogic().getLogicDeleteValue());
        assertEquals("0", policy(TextDeleted.class).getLogic().getLogicNotDeleteValue());
        ReactiveEntityPolicy raw = policy(Document.class);
        assertNull(raw.getLogic());
        assertNull(raw.getVersionField());
        assertNull(raw.nextVersion(new Document()));
    }

    @Test
    public void supportsBothIntegerWidthsAndPreventsOverflowBeforeUpdating() {
        Count count = new Count();
        ReactiveEntityPolicy policy = policy(Count.class);
        assertThrows(IllegalArgumentException.class, () -> policy.nextVersion(count));
        Document document = new Document();
        policy.prepareInsert(count, document);
        assertEquals(0, document.get("version"));
        assertEquals(Integer.valueOf(0), count.version);
        assertEquals(1, policy.nextVersion(count));
        count.version = Integer.MAX_VALUE;
        assertThrows(ArithmeticException.class, () -> policy.nextVersion(count));
        assertThrows(ArithmeticException.class, () -> policy.setVersion(count, Long.MAX_VALUE));
        assertEquals(Integer.valueOf(Integer.MAX_VALUE), count.version);
        LongDeleted primitive = new LongDeleted();
        assertEquals(1, policy(LongDeleted.class).nextVersion(primitive));
        LongVersion wide = new LongVersion();
        wide.version = Long.MAX_VALUE;
        assertThrows(ArithmeticException.class, () -> policy(LongVersion.class).nextVersion(wide));
    }

    @Test
    public void rejectsConflictingRulesAtConstruction() {
        for (Class<?> unsupported : Arrays.asList(Ambiguous.class, InvalidBoolean.class, EqualValues.class,
                WrongType.class, DuplicateColumn.class, IdVersion.class, DuplicateVersion.class,
                DuplicateDelete.class, ExcludedVersion.class, FloatingVersion.class)) {
            assertThrows(unsupported.getName(), IllegalArgumentException.class, () -> policy(unsupported));
        }
    }

    static class BaseRecord { @Version @CollectionField("revision") Long version; }
    static class Record extends BaseRecord { @CollectionLogic @CollectionField("is_deleted") Boolean deleted; }
    static class Custom {
        @CollectionLogic(value = "ACTIVE", delval = "DELETED", delType = LogicDataType.STRING) String status;
    }
    @IgnoreLogic static class Ignored extends Custom {}
    static class Count { @CollectionLogic Integer deleted; @Version Integer version; }
    static class LongDeleted { @CollectionLogic long deleted; @Version int version; }
    static class LongVersion { @Version long version; }
    static class TextDeleted { @CollectionLogic String deleted; }
    static class Ambiguous { @CollectionLogic @Version Integer status; }
    static class InvalidBoolean { @CollectionLogic(delval = "yes") boolean deleted; }
    static class EqualValues { @CollectionLogic(value = "1") Integer deleted; }
    static class WrongType { @CollectionLogic(delType = LogicDataType.INTEGER) String deleted; }
    static class DuplicateColumn extends Record { @CollectionField("revision") Integer copied; }
    static class IdVersion { @ID @Version Long key; }
    static class DuplicateVersion extends BaseRecord { @Version Long version2; }
    static class DuplicateDelete extends Record { @CollectionLogic Integer deleted2; }
    static class ExcludedVersion { @Version @CollectionField(exist = false) long revision; }
    static class FloatingVersion { @Version double revision; }
}
