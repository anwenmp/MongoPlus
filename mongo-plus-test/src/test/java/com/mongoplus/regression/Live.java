package com.mongoplus.regression;

import com.mongodb.client.*;
import com.mongoplus.annotation.ID;
import com.mongoplus.annotation.collection.CollectionName;
import com.mongoplus.cache.global.ListenerCache;
import com.mongoplus.handlers.collection.*;
import com.mongoplus.listener.Listener;
import com.mongoplus.mapper.*;
import com.mongoplus.model.command.*;
import org.bson.*;
import org.junit.jupiter.api.*;
import org.yaml.snakeyaml.Yaml;
import java.nio.file.*;
import java.lang.reflect.*;
import java.util.*;
import java.util.function.Function;
import static org.junit.jupiter.api.Assertions.*;

@TestInstance(TestInstance.Lifecycle.PER_CLASS)
abstract class Live implements Listener {
    @CollectionName("mp_it_placeholder")
    public static class Row {
        @ID public String id;
        public Integer score;
        public String tag;
        public List<Integer> nums;
        public List<Document> items;
        public List<Document> getItems() { return items; }
        public String oid;
        public String getOid() { return oid; }
        public Object loc;
        public Object xy;
        public Object getLoc() { return loc; }
        public Object getXy() { return xy; }
        public Integer changed;
        public Integer getChanged() { return changed; }
        public Integer getScore() { return score; }
        public String getTag() { return tag; }
        public List<Integer> getNums() { return nums; }
        public String getId() { return id; }
    }

    Map<?,?> settings;
    Containers container;
    final List<String> clusters = new ArrayList<>();
    BaseMapper base;
    MongoMapper<Row> mapper;
    MongoDatabase db;
    MongoCollection<Document> raw;
    String name;
    Path dir;
    final Set<String> owned = new LinkedHashSet<>();
    private final Map<String,Integer> releasedAt = new HashMap<>();

    void confirmDropped(String collection) throws Exception {
        assertTrue(owned.contains(collection));
        assertEquals(collection,wire("drop").getString("drop"));
        assertNull(db.listCollectionNames().filter(new Document("name",collection)).first());
        // This case has already removed the collection. Only the preceding commands can reference it.
        releasedAt.put(collection,commands.size());
        owned.remove(collection);
        log("resources.tsv",collection+"\tCLEAN");
    }
    final List<Document> commands = new ArrayList<>();
    final List<String> success = new ArrayList<>();
    final List<Document> results = new ArrayList<>();
    // A listener may reject a command before the server sees it. Keep the attempt, never invent a response.
    final List<Document> blocked = new ArrayList<>();

    @BeforeAll void start() throws Exception {
        Path output = Path.of(System.getProperty("live.output"));
        String run = Files.readString(output.resolve("run.txt"));
        dir = output.resolve(run);
        name = run + "_" + getClass().getSimpleName().replace("LiveIT", "").toLowerCase(Locale.ROOT);
        Map<?,?> yaml;
        try (var in = Files.newInputStream(Path.of(System.getProperty("live.root"),
                "mongo-plus-test/src/main/resources/application.yml"))) {
            yaml = new Yaml().load(in);
        }
        settings = (Map<?,?>) ((Map<?,?>) ((Map<?,?>) yaml.get("mongo-plus")).get("data")).get("mongodb");
        container = Containers.open();
        base = container.mapper();
        var client = base.getMongoPlusClient();
        var bound = client.getBaseProperty();
        assertTrue(Objects.equals(settings.get("host"), bound.getHost())
                && Objects.equals(settings.get("database"), bound.getDatabase())
                && Objects.equals(settings.get("srv"), bound.isSrv()), "Wrong YAML binding");
        db = client.getMongoClient().getDatabase(bound.getDatabase());
        awaitReady(db);
        ListenerCache.listeners.add(this);
        AnnotationOperate.setAnnotationHandler(new AnnotationHandler() {
            @Override @SuppressWarnings("unchecked")
            public <T,R> R getProperty(T obj, Function<? super T,? extends R> f) {
                R v = f.apply(obj);
                if ("mp_it_target".equals(v)) {
                    if (!owned.contains(name+"_target")) throw new IllegalStateException("Missing output collection");
                    return (R) (name+"_target");
                }
                return "mp_it_placeholder".equals(v) ? (R) name : v;
            }
        });
        raw = create(name);
        mapper = bind(Row.class);
        seed();
    }

    static void awaitReady(MongoDatabase target) {
        // On a cold connection retry only a read-only probe. Never replay a write or a test.
        for (int attempt=1;;attempt++) {
            try {
                assertEquals(1.0,((Number)target.runCommand(new Document("ping",1)).get("ok")).doubleValue());
                break;
            } catch (com.mongodb.MongoTimeoutException | com.mongodb.MongoSocketOpenException ex) {
                if (attempt==5) throw ex;
                System.err.println("MongoDB ping failed before initial use, attempt "+attempt+" ("+ex.getClass().getSimpleName()+")");
                try { Thread.sleep(1000); }
                catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                    throw new IllegalStateException("Interrupted during server selection",interrupted);
                }
            }
        }
    }

    <T> MongoMapper<T> bind(Class<T> type) {
        var m = new MongoMapperImpl<T>();
        m.setBaseMapper(base);
        m.setClazz(type);
        assertEquals(raw.getNamespace(), m.getCollection().getNamespace());
        assertEquals(name, base.getMongoPlusClient().getCollectionName(type));
        return m;
    }

    MongoCollection<Document> create(String n) throws Exception {
        assertTrue(n.matches("mp_it_[a-f0-9]{32}_[a-z0-9_]+([.](files|chunks))?") && n.startsWith(name));
        db.createCollection(n);
        owned.add(n);
        log("resources.tsv", n + "\tCREATED");
        return db.getCollection(n);
    }

    static List<Document> data() {
        List<Document> list = new ArrayList<>();
        for (int i = 1; i <= 4; i++)
            list.add(new Document("_id", "r"+i).append("score", i).append("tag", i%2==0?"blue":"red")
                    .append("nums", List.of(i, i+1)));
        return list;
    }
    void seed() { raw.insertMany(data()); }

    @AfterAll void clean() throws Exception {
        List<Throwable> failures = new ArrayList<>();
        for (String n : owned) {
            try {
                db.getCollection(n).drop();
                assertNull(db.listCollectionNames().filter(new Document("name", n)).first());
                log("resources.tsv", n + "\tCLEAN");
            } catch (Throwable ex) {
                failures.add(ex);
                try { log("resources.tsv", n + "\tCLEANUP_FAILED\t" + ex.getClass().getSimpleName()); }
                catch (Exception logFailure) { failures.add(logFailure); }
            }
        }
        ListenerCache.listeners.remove(this);
        if (container != null) container.close();
        assertTrue(failures.isEmpty(), () -> "Cleanup failed: " + failures);
    }

    void log(String file, String line) throws Exception {
        Files.writeString(dir.resolve(file), line+"\n", StandardOpenOption.CREATE, StandardOpenOption.APPEND);
    }

    public int getOrder() { return 0; }
    public void commandStarted(CommandStarted event) {
        var started = event.getCommandStartedEvent();
        clusters.add(started.getConnectionDescription().getConnectionId().getServerId().getClusterId().getValue());
        var copy = BsonDocument.parse(started.getCommand().toJson());
        for (String key : List.of("$clusterTime","lsid","$db","signature")) copy.remove(key);
        commands.add(Document.parse(copy.toJson()));
    }
    public void commandSucceeded(CommandSucceeded event) {
        String op = event.getCommandSucceededEvent().getCommandName();
        success.add(op);
        BsonDocument reply = event.getResponse();
        var summary = new BsonDocument();
        for (String key : List.of("ok","n","nModified","values","value","numIndexesAfter"))
            if (reply.containsKey(key)) summary.put(key,reply.get(key));
        if (reply.containsKey("cursor") && !op.equals("listCollections")) {
            var cursor = reply.getDocument("cursor");
            for (String key:List.of("firstBatch","nextBatch"))
                if (cursor.containsKey(key)) summary.put(key,cursor.get(key));
        }
        results.add(Document.parse(summary.toJson()));
    }
    public void commandFailed(CommandFailed event) {
        results.add(new Document("error",event.getClass().getSimpleName()));
    }
    void reset() { commands.clear(); success.clear(); clusters.clear(); results.clear(); }

    static Method api(Class<?> owner,String name,Class<?>... params) {
        try { return owner.getMethod(name,params); }
        catch (ReflectiveOperationException ex) { throw new AssertionError(ex); }
    }

    static List<Method> methods(Class<?> api, String names) {
        var selected = Set.of(names.split(" "));
        return Arrays.stream(api.getMethods()).filter(m -> !m.isBridge() && !m.isSynthetic()
                && selected.contains(m.getName())).sorted(Comparator.comparing(Live::key)).toList();
    }

    final Set<String> verified = new LinkedHashSet<>();
    void cover(Method method) { verified.add(key(method)); }

    Object invoke(Method m, Object target, List<Object> args) throws Throwable {
        try {
            Object value = m.invoke(target, args.toArray());
            cover(m);
            if (target == null) return value;
            Method implementation = target.getClass().getMethod(m.getName(),m.getParameterTypes());
            if (!implementation.isBridge() && !implementation.isSynthetic()) cover(implementation);
            return value;
        }
        catch (InvocationTargetException e) { throw e.getCause(); }
    }

    Document wire(String operation) {
        assertTrue(success.contains(operation), () -> "No acknowledged " + operation + ": " + commands);
        Document cmd = commands.stream().filter(c -> c.containsKey(operation)).findFirst().orElseThrow();
        assertTrue(owned.contains(cmd.getString(operation)), "Unexpected namespace");
        return cmd;
    }

    static String key(Method m) {
        return m.getDeclaringClass().getName()+"#"+m.getName()+"("+String.join(",",
                Arrays.stream(m.getParameterTypes()).map(Class::getTypeName).toList())+")";
    }
    private static final Set<String> COLLECTION_COMMANDS=Set.of(
            "find","insert","update","delete","findAndModify","distinct","count","aggregate",
            "create","drop","createIndexes","dropIndexes","listIndexes","createSearchIndexes",
            "dropSearchIndex","updateSearchIndex");

    private void verifyEvidence() {
        assertFalse(success.isEmpty());
        assertEquals(commands.size(),results.size(),"Missing Driver outcome");
        boolean acknowledged=false;
        for (int i=0;i<commands.size();i++) {
            Document cmd=commands.get(i);
            String op=cmd.keySet().iterator().next();
            if ("getMore".equals(op)) assertTrue(owned.contains(cmd.get("collection")),"Unexpected cursor namespace");
            if (COLLECTION_COMMANDS.contains(op) && cmd.get(op) instanceof String target) {
                assertTrue(owned.contains(target) || i<releasedAt.getOrDefault(target,0),"Unowned collection in "+op);
                if (results.get(i).get("ok") instanceof Number ok && ok.doubleValue()==1.0) acknowledged=true;
            }
            for (Document stage:cmd.getList("pipeline",Document.class,List.of())) {
                for (String key:List.of("$out","$merge","$unionWith","$lookup","$graphLookup")) {
                    Object target=stage.get(key);
                    if (target instanceof Document d) target=d.getOrDefault("into",d.getOrDefault("from",d.get("coll")));
                    if (target instanceof Document d) target=d.get("coll");
                    if (target!=null) assertTrue(owned.contains(target),"Unowned pipeline namespace in "+key);
                }
            }
        }
        assertTrue(acknowledged,"No acknowledged operation on an owned collection");
    }

    interface Check { void run() throws Throwable; }
    DynamicTest test(String title, Method method, Check check) {
        return DynamicTest.dynamicTest(title, () -> {
            reset();
            verified.clear();
            blocked.clear();
            releasedAt.clear();
            cover(method);
            String status = "FAIL";
            String reason = "";
            try {
                check.run();
                verifyEvidence();
                status = "PASS";
            } catch (org.opentest4j.TestAbortedException ex) {
                status = "NOT_RUN";
                reason = ex.getMessage();
                throw ex;
            } catch (Throwable ex) {
                reason = ex.getClass().getSimpleName();
                throw ex;
            } finally {
                log("cases.jsonl", new Document("test", getClass().getSimpleName()+"."+title)
                        .append("api", key(method)).append("signatures",new ArrayList<>(verified)).append("status", status).append("reason", reason)
                        .append("blocked",blocked).append("commands", commands).append("results",results).toJson());
            }
        });
    }
}
