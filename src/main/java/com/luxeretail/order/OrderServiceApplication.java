package com.luxeretail.order;

import java.util.Arrays;
import org.flywaydb.core.Flyway;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.scheduling.annotation.EnableScheduling;

@SpringBootApplication
@EnableScheduling
public class OrderServiceApplication {
    public static void main(String[] args) {
        MigrationArguments migration = MigrationArguments.parse(args);
        if (migration != null) {
            runMigration(migration);
            return;
        }
        SpringApplication.run(OrderServiceApplication.class, args);
    }

    /**
     * Runs only Flyway and exits. Used by the deployment migration task so the
     * application never starts against a schema that has not been migrated yet.
     */
    private static void runMigration(MigrationArguments migration) {
        Flyway flyway = Flyway.configure()
                .dataSource(required("SPRING_DATASOURCE_URL"),
                        required("SPRING_DATASOURCE_USERNAME"),
                        required("SPRING_DATASOURCE_PASSWORD"))
                .locations("classpath:db/migration")
                .baselineOnMigrate(Boolean.parseBoolean(env("FLYWAY_BASELINE_ON_MIGRATE", "false")))
                .load();

        if (migration.command.equals("status") || migration.command.equals("info")) {
            Arrays.stream(flyway.info().all()).forEach(info -> System.out.println(
                    info.getVersion() + " " + info.getState() + " " + info.getDescription()));
            return;
        }
        if (migration.command.equals("validate")) {
            flyway.validate();
            System.out.println("Flyway validation passed");
            return;
        }
        var result = flyway.migrate();
        System.out.println("Flyway applied " + result.migrationsExecuted
                + " migration(s); schema version " + result.targetSchemaVersion);
    }

    private static String required(String name) {
        String value = System.getenv(name);
        if (value == null || value.isBlank()) {
            throw new IllegalStateException(name + " is required for --migrate");
        }
        return value;
    }

    private static String env(String name, String fallback) {
        String value = System.getenv(name);
        return value == null || value.isBlank() ? fallback : value;
    }

    private record MigrationArguments(String command) {
        static MigrationArguments parse(String[] args) {
            for (String arg : args) {
                if (arg.equals("--migrate")) {
                    return new MigrationArguments("up");
                }
                if (arg.startsWith("--migrate=")) {
                    String command = arg.substring("--migrate=".length()).toLowerCase(java.util.Locale.ROOT);
                    if (!java.util.Set.of("up", "status", "info", "validate").contains(command)) {
                        throw new IllegalArgumentException("Usage: --migrate[=up|status|info|validate]");
                    }
                    return new MigrationArguments(command);
                }
            }
            return null;
        }
    }
}
