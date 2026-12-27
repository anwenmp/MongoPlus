package com.mongoplus.regression;

import java.nio.file.*;
import java.util.UUID;

public class LiveTestPlan {
    public static void main(String[] args) throws Exception {
        Path build = Path.of(args[1]);
        Path output = Files.createDirectories(build.resolve("live-report"));
        Path yaml = Path.of(args[0], "mongo-plus-test/src/main/resources/application.yml");
        if (Files.mismatch(yaml, build.resolve("classes/application.yml")) != -1)
            throw new IllegalStateException("YAML differs from shared application.yml");
        String run = "mp_it_" + UUID.randomUUID().toString().replace("-", "");
        Files.createDirectory(output.resolve(run));
        Files.writeString(output.resolve("run.txt"), run);
    }
}
