package com.mongoplus.regression;

import org.bson.Document;
import java.nio.file.*;
import java.util.*;
import javax.xml.parsers.DocumentBuilderFactory;

/** Failsafe runs this before verify even on assertion failure. Never infer coverage from test discovery. */
public final class LiveReport {
    static final List<String> PROFILES = List.of("boot3","boot4","solon");
    private static List<String> requiredSuites(Path root) throws java.io.IOException {
        try (var files = Files.list(root.resolve("mongo-plus-test/src/test/java/com/mongoplus/regression"))) {
            return files.map(f -> f.getFileName().toString()).filter(s -> s.endsWith("LiveIT.java"))
                    .map(s -> s.substring(0,s.length()-"LiveIT.java".length())).sorted().toList();
        }
    }

    public static void main(String[] args) throws Exception {
        Path root = Path.of(args[0]).toAbsolutePath().normalize();
        Path build = Path.of(args[1]);
        String profile = build.getParent().getParent().getParent().getFileName().toString().replace("mongo-plus-test-","");
        if (!PROFILES.contains(profile)) throw new IllegalArgumentException(profile);
        String label = build.getFileName().toString();
        Path report = Files.createDirectories(root.resolve("mongo-plus-test/target/reports/"+label));
        if (args.length>2) {
            if (!Files.isRegularFile(report.resolve(profile+".verified")))
                throw new IllegalStateException("No verified evidence for "+profile);
            return;
        }
        Path out = build.resolve("live-report");
        Path dir = out.resolve(Files.readString(out.resolve("run.txt")));
        boolean partial = !System.getProperty("it.test","").isBlank();
        var errors = new ArrayList<String>();
        List<String> cases = Files.exists(dir.resolve("cases.jsonl"))?Files.readAllLines(dir.resolve("cases.jsonl")):List.of();
        var unique = new HashSet<String>();
        int failed = 0, skipped = 0;
        var suites = new HashSet<String>();
        for (var line:cases) {
            var c = Document.parse(line);
            String id = c.getString("test");
            suites.add(id.split("\\.")[0]);
            if (!unique.add(id)) errors.add("Duplicate "+id);
            if ("FAIL".equals(c.get("status"))) failed++;
            else if ("NOT_RUN".equals(c.get("status"))) skipped++;
            else if (!"PASS".equals(c.get("status")) || c.getList("commands",Document.class).isEmpty()
                    || c.getList("signatures",String.class).isEmpty()
                    || c.getList("commands",Document.class).size()!=c.getList("results",Document.class).size())
                errors.add("Missing live evidence "+id);
        }
        if (cases.isEmpty()) errors.add("No live tests");
        if (!partial) for (String suite:requiredSuites(root))
            if (!suites.contains(suite+"LiveIT")) errors.add("Missing "+suite);
        var summary = DocumentBuilderFactory.newInstance().newDocumentBuilder()
                .parse(build.resolve("failsafe-reports/failsafe-summary.xml").toFile());
        int completed = Integer.parseInt(summary.getElementsByTagName("completed").item(0).getTextContent());
        int failures = Integer.parseInt(summary.getElementsByTagName("errors").item(0).getTextContent())
                + Integer.parseInt(summary.getElementsByTagName("failures").item(0).getTextContent());
        int aborted = Integer.parseInt(summary.getElementsByTagName("skipped").item(0).getTextContent());
        if (completed!=cases.size() || failed!=failures || skipped!=aborted)
            errors.add("Failsafe mismatch: "+completed+" tests, "+failures+" failures, "+aborted+" skipped");
        List<String> resources = Files.exists(dir.resolve("resources.tsv"))?
                Files.readAllLines(dir.resolve("resources.tsv")):List.of();
        var created = new HashSet<String>();
        var clean = new HashSet<String>();
        for (var row : resources) {
            String[] pair = row.split("\t");
            if (!pair[0].startsWith(dir.getFileName()+"_")) errors.add("Wrong run "+pair[0]);
            if (pair[1].equals("CREATED")) created.add(pair[0]);
            else if (pair[1].equals("CLEAN")) clean.add(pair[0]);
            else errors.add(row);
        }
        if (created.isEmpty() || !created.equals(clean)) errors.add("Unconfirmed cleanup");
        synchronized (report.toString().intern()) {
            Files.write(report.resolve(profile+".jsonl"),cases);
            Files.write(report.resolve(profile+"-resources.tsv"),resources);
            Files.write(report.resolve(profile+"-errors.txt"),errors);
            Files.writeString(report.resolve(profile+"-lifecycle-failures.txt"),String.valueOf(Math.max(0,failures-failed)));
            if (!Files.exists(report.resolve("inventory.tsv"))) {
                Inventory inventory = new Inventory();
                inventory.scan(root);
                Files.write(report.resolve("inventory.tsv"),inventory.entries.keySet());
            }
            render(report,partial,root);
            if (!errors.isEmpty()) throw new IllegalStateException(errors.toString());
            Files.writeString(report.resolve(profile+".verified"),"evidence checked");
        }
    }

    static String scoped(String signature,String profile) {
        return signature.startsWith("com.mongoplus.annotation.SpelAnnotationHandler#")
                || signature.startsWith("com.mongoplus.config.MongoPlusConfiguration#spelAnnotationHandler(")
                || signature.startsWith("com.mongoplus.config.MongoPropertyConfiguration#init(")
                || signature.startsWith("com.mongoplus.property.EncryptionPostProcessor#postProcessEnvironment(")
                ? profile+"/"+signature : signature;
    }

    static String family(String api) {
        String owner = api.substring(0,api.indexOf('#')).replaceFirst("^com[.]mongoplus[.]","");
        if (owner.startsWith("conditions.interfaces.query.") && !owner.contains(".query.condition.")
                && !owner.endsWith(".BaseQueryCondition")) return "Query";
        if (owner.startsWith("conditions.interfaces.update.") && !owner.endsWith(".BaseUpdateCondition")
                && !owner.endsWith(".Holder")) return "Update";
        return switch (owner) {
            case "conditions.query.QueryWrapper","conditions.query.ChainQuery" -> "Query";
            case "conditions.update.UpdateWrapper","conditions.update.ChainUpdate" -> "Update";
            case "mapper.MongoMapper","mapper.BaseMapper","mapper.Mapper","mapper.SuperMapper",
                    "repository.IRepository" -> "Mapper and repository";
            case "index.BaseIndex","index.Index","index.SuperIndex" -> "Index";
            case "aggregate.Aggregate","aggregate.AggregateOptions","aggregate.ChainAggregate",
                    "aggregate.pipeline.Project","aggregate.pipeline.Projections","aggregate.pipeline.Sorts",
                    "aggregate.pipeline.Accumulators","aggregate.pipeline.AggregateOperator" -> "Aggregation";
            case "toolkit.Filters","toolkit.Wrappers","toolkit.ChainWrappers",
                    "conditions.operation.ConditionOperators","conditions.interfaces.ConditionOperators" -> "Builders";
            default -> "";
        };
    }

    static void render(Path report,boolean partial,Path root) throws Exception {
        var coverage = new TreeMap<String,Set<String>>();
        var bad = new HashSet<String>();
        var notRun = new HashSet<String>();
        List<String> matrix = new ArrayList<>(List.of("profile\tstatus\ttest\tapi\treason"));
        List<String> resources = new ArrayList<>(List.of("profile\tcollection\tevent"));
        List<String> overview = new ArrayList<>(List.of("# MongoPlus live regression — "+report.getFileName(),
                "", "| Runtime | PASS | FAIL | NOT_RUN | Created | Clean |","|---|---:|---:|---:|---:|---:|"));
        int pass=0, fail=0, skip=0, created=0, clean=0;
        List<String> issues = new ArrayList<>();
        for (String profile:PROFILES) {
            var file = report.resolve(profile+".jsonl");
            if (!Files.exists(file)) { issues.add(profile+" missing"); continue; }
            List<String> errors = Files.readAllLines(report.resolve(profile+"-errors.txt"));
            issues.addAll(errors);
            int ok=0, na=0, made=0, removed=0;
            int ko=Integer.parseInt(Files.readString(report.resolve(profile+"-lifecycle-failures.txt")));
            for (String line:Files.readAllLines(file)) {
                Document c = Document.parse(line);
                String test = c.getString("test");
                String status = c.getString("status");
                if (status.equals("PASS")) ok++;
                else {
                    if (status.equals("NOT_RUN")) na++; else ko++;
                    issues.add(profile+" "+test+" "+status+" "+c.getString("reason"));
                }
                for (String api:c.getList("signatures",String.class)) {
                    matrix.add(String.join("\t",profile,status,test,api,c.getString("reason")));
                    String signature = scoped(api,profile);
                    if (status.equals("PASS")) coverage.computeIfAbsent(signature,k->new TreeSet<>()).add(test);
                    else if (status.equals("FAIL")) bad.add(signature);
                    else notRun.add(signature);
                }
            }
            for (var row:Files.readAllLines(report.resolve(profile+"-resources.tsv"))) {
                resources.add(profile+"\t"+row);
                if (row.endsWith("\tCREATED")) made++;
                if (row.endsWith("\tCLEAN")) removed++;
            }
            overview.add("| "+profile+" | "+ok+" | "+ko+" | "+na+" | "+made+" | "+removed+" |");
            pass+=ok; fail+=ko; skip+=na; created+=made; clean+=removed;
        }
        overview.add("| **Total** | "+pass+" | "+fail+" | "+skip+" | "+created+" | "+clean+" |");
        var inventory = Files.readAllLines(report.resolve("inventory.tsv"));
        var apiRows = new ArrayList<String>();
        var gaps = new ArrayList<String>();
        var counts = new TreeMap<String,int[]>();
        var families = new TreeMap<String,int[]>();
        var browser = new ArrayList<List<String>>();
        var focus = new ArrayList<>(List.of("family\tmodule\tapi\tstatus\ttests"));
        Set<String> unknown = new TreeSet<>(coverage.keySet());
        for (String entry:inventory) {
            String[] fields = entry.split("\t");
            String api = scoped(fields[1],fields[0].equals("mongo-plus-boot4-starter")?"boot4":"boot3");
            unknown.remove(api);
            boolean hit = coverage.containsKey(api) && !bad.contains(api);
            int[] pair = counts.computeIfAbsent(fields[0],k->new int[2]);
            pair[1]++;
            if (hit) pair[0]++; else gaps.add(entry);
            String status = hit?"COVERED":bad.contains(api)?"FAILED":notRun.contains(api)?"NOT_RUN":"UNCOVERED";
            String tests = String.join(" | ",coverage.getOrDefault(api,Set.of()));
            apiRows.add(entry+"\t"+status+"\t"+tests);
            String group = family(fields[1]);
            browser.add(List.of(fields[0],fields[1],status,tests,group));
            if (!group.isEmpty()) {
                int[] f = families.computeIfAbsent(group,k -> new int[2]);
                f[1]++;
                if (hit) f[0]++;
                focus.add(group+"\t"+apiRows.get(apiRows.size()-1));
            }
        }
        String business=BusinessReport.render(root,report,browser,matrix,overview);
        int total = inventory.size(), covered = total-gaps.size();
        overview.add("");
        overview.add(String.format(Locale.ROOT,"**Verified public method signatures** %d / %d (%.2f%%). Uncovered %d.",
                covered,total,100.0*covered/total,gaps.size()));
        overview.add("");
        int[] common = counts.get("mongo-plus-boot");
        int six = total-common[1], sixHits = covered-common[0];
        overview.add(String.format(Locale.ROOT,"Six requested modules excluding shared mongo-plus-boot %d / %d (%.2f%%). Uncovered %d.",
                sixHits,six,100.0*sixHits/six,six-sixHits));
        overview.add("");
        overview.add("| Module | Covered | Public |");
        overview.add("|---|---:|---:|");
        counts.forEach((k,v)->overview.add("| "+k+" | "+v[0]+" | "+v[1]+" |"));
        overview.add("");
        overview.add("| Selected API groups (focus.tsv) | Covered | Public |");
        overview.add("|---|---:|---:|");
        families.forEach((k,v)->overview.add("| "+k+" | "+v[0]+" | "+v[1]+" |"));
        overview.add("| **Selected total** | "+families.values().stream().mapToInt(v->v[0]).sum()+" | "+(focus.size()-1)+" |");
        overview.add("");
        overview.add("Public methods on public types in the seven compiled modules. Erased parameter types distinguish overloads. "
                +"Declarations and directly dispatched implementations are separate. Constructors and synthetic bridges are excluded. "
                +"A signature needs a passing case and no failing case. Runtime repetitions count once.");
        overview.add("");
        overview.add("The second data source uses a separate client on the same YAML deployment. Search and vector checks await READY and compare query results.");
        if (partial) overview.add("**Filtered run**");
        if (!unknown.isEmpty()) issues.add("Unresolved signatures "+unknown);
        if (!issues.isEmpty()) {
            overview.add("## Failures, skipped cases or incomplete evidence");
            issues.forEach(s->overview.add("- "+s));
        }
        apiRows.add(0,"module\tapi\tstatus\ttests");
        gaps.add(0,"module\tapi");
        Files.write(report.resolve("api.tsv"),apiRows);
        Files.write(report.resolve("focus.tsv"),focus);
        Files.write(report.resolve("uncovered.tsv"),gaps);
        Files.write(report.resolve("cases.tsv"),matrix);
        Files.write(report.resolve("cleanup.tsv"),resources);
        Files.write(report.resolve("README.md"),overview);
        String template = Files.readString(root.resolve("mongo-plus-test/src/test/resources/build/report.html"));
        String note = partial ? "筛选执行，详见汇总" : issues.isEmpty() ? "完整批次" : "有未完成、跳过或失败项，请检查汇总";
        Files.writeString(report.resolve("index.html"),template.replace("__RUN__",report.getFileName().toString())
                .replace("__BUSINESS__",business).replace("__SIX__",sixHits+" / "+six).replace("__ALL__",covered+" / "+total)
                .replace("__NOTE__",note).replace("__PASS__",String.valueOf(pass))
                .replace("__FAIL__",fail+" / "+skip).replace("__CLEAN__",clean+" / "+created)
                .replace("__DATA__",new Document("rows",browser).toJson().replace("<","\\u003c")));
        Files.writeString(root.resolve("mongo-plus-test/target/reports/latest.txt"),report.getFileName().toString());
        System.out.println("Live report "+report+" PASS="+pass+" FAIL="+fail+" NOT_RUN="+skip+" API="+covered+"/"+total);
        if (!unknown.isEmpty()) throw new IllegalStateException("Unindexed test targets "+unknown);
    }
}
