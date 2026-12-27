package com.mongoplus.regression;

import java.io.IOException;
import java.nio.file.*;
import java.util.*;

/** Freeze the original missing signatures. Exclusions are explicit and never inferred by name. */
final class BusinessReport {
    private static final String HEADER = "module\tapi\tstatus\ttests\treason";
    private static final String COMMON = "mongo-plus-boot";
    private static final class Totals {
        int hit, excluded, skipped, failed, uncovered;
        void add(String status) {
            switch(status) {
                case "COVERED" -> hit++;
                case "EXCLUDED" -> excluded++;
                case "NOT_RUN" -> skipped++;
                case "FAILED" -> failed++;
                default -> uncovered++;
            }
        }
        String ratio() {
            int all=hit+failed+skipped+uncovered;
            return String.format(Locale.ROOT,"%d / %d (%.2f%%)", hit, all, all==0?0:100.0*hit/all);
        }
        String row(String name) {
            return "| "+name+" | "+ratio()+" | "+excluded+" | "+skipped+" | "+failed+" | "+uncovered+" |";
        }
    }

    static String render(Path root,Path report,List<List<String>> browser,List<String> matrix,
                         List<String> overview) throws IOException {
        var dir = root.resolve("mongo-plus-test/coverage");
        var baseline = new HashSet<>(Files.readAllLines(dir.resolve("baseline.tsv")));
        if (baseline.size()!=2417) throw new IOException("Invalid baseline size");
        var omit = new HashMap<String,String>();
        try (var paths=Files.list(dir)) {
            for (var path:paths.filter(f->f.toString().endsWith(".tsv")&&!f.endsWith("baseline.tsv")).toList()) {
                for (String line:Files.readAllLines(path)) {
                    if (line.isBlank()) continue;
                    String[] a=line.split("\t",-1);
                    String key=a[0]+"\t"+a[1];
                    if(a.length!=4 || !a[2].equals("EXCLUDED") || a[3].isBlank() || !baseline.contains(key)
                            || omit.put(key,a[3])!=null) throw new IOException("Invalid exclusion "+key);
                }
            }
        }
        Map<String,Set<String>> attempted = new HashMap<>(), reasons = new HashMap<>();
        for (String line:matrix.subList(1,matrix.size())) {
            String[] a = line.split("\t",-1);
            if ("PASS".equals(a[1])) continue;
            String api=LiveReport.scoped(a[3],a[0]);
            attempted.computeIfAbsent(api,k->new TreeSet<>()).add(a[2]);
            reasons.computeIfAbsent(api,k->new TreeSet<>()).add(a[0]+" "+a[1]+" "+a[4]);
        }
        var original=new ArrayList<>(List.of(HEADER));
        var business=new ArrayList<>(List.of(HEADER));
        var excluded=new ArrayList<>(List.of(HEADER));
        var gaps=new ArrayList<>(List.of(HEADER));
        var totals=new Totals();
        var prior=new Totals();
        Map<String,Totals> modules=new TreeMap<>();
        for(int i=0;i<browser.size();i++) {
            var b=browser.get(i);
            String module=b.get(0), sig=b.get(1), status=b.get(2), tests=b.get(3);
            if(COMMON.equals(module)) continue;
            String key=module+"\t"+sig;
            String scoped=LiveReport.scoped(sig,module.equals("mongo-plus-boot4-starter")?"boot4":"boot3");
            boolean tracked=baseline.remove(key);
            String reason="";
            if ("UNCOVERED".equals(status) && omit.containsKey(key)) {
                status="EXCLUDED";
                reason=omit.get(key);
            } else if(!"COVERED".equals(status)) {
                tests=String.join(" | ",attempted.getOrDefault(scoped,Set.of()));
                reason=String.join(" | ",reasons.getOrDefault(scoped,Set.of()));
            }
            String row=String.join("\t",key,status,tests,reason);
            if(tracked) {original.add(row);prior.add(status);}
            totals.add(status);
            modules.computeIfAbsent(module,k->new Totals()).add(status);
            if(status.equals("EXCLUDED")) excluded.add(row);
            else {
                business.add(row);
                if(!status.equals("COVERED")) gaps.add(row);
            }
            browser.set(i,List.of(module,sig,status,tests,b.get(4),reason,tracked?"baseline":""));
        }
        for(String missing:new TreeSet<>(baseline)) {
            original.add(missing+"\tREMOVED\t\tNo longer in public inventory");
            prior.add("REMOVED");
        }
        Files.write(report.resolve("baseline-2417.tsv"),original);
        Files.write(report.resolve("excluded.tsv"),excluded);
        Files.write(report.resolve("business-api.tsv"),business);
        Files.write(report.resolve("business-uncovered.tsv"),gaps);
        overview.addAll(List.of("", "## Six requested modules after reviewed exclusions", "",
                "| Scope | Covered / in scope | Excluded | NOT_RUN | Failed | Missing or removed |",
                "|---|---:|---:|---:|---:|---:|",prior.row("Original 2417"),totals.row("All six")));
        modules.forEach((k,v)->overview.add(v.row(k)));
        overview.addAll(List.of("", "The original 2417 are in baseline-2417.tsv. Only audited trivial declarations without live coverage are excluded. "
                +"See excluded.tsv for reasons. business-api.tsv includes every remaining signature, including NOT_RUN in the denominator. "
                +"See business-uncovered.tsv for gaps, cases.tsv for runtime outcomes. Raw totals below retain all declarations.",""));
        return totals.ratio();
    }
}
