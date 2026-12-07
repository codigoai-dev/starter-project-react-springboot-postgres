package app.backend;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;

/**
 * npm run migrate. Runs plain SQL once each: core migrations, then every feature's backend/db/migrations/*.sql
 * (required features first), then every backend/db/seed.sql. Applied files are recorded in schema_migrations.
 */
final class Migrate {

    private record Script(String id, Path file) {
    }

    private static String setting(String name, String fallback) throws IOException {
        if (System.getenv(name) != null) return System.getenv(name);
        Path env = Path.of(".env");
        if (Files.exists(env)) {
            for (String line : Files.readAllLines(env)) {
                if (line.startsWith(name + "=")) return line.substring(name.length() + 1).strip();
            }
        }
        return fallback;
    }

    private static void visit(String id, Map<String, Manifests.Module> all, Set<String> ordered, Set<String> seen) {
        Manifests.Module module = all.get(id);
        if (module == null || !seen.add(id)) return;
        for (Object need : module.requires()) visit((String) need, all, ordered, seen);
        if (module.manifest().get("replaces") instanceof String old) visit(old, all, ordered, seen);
        ordered.add(id);
    }

    private static List<Script> scripts() throws IOException {
        Map<String, Manifests.Module> all = Manifests.features();
        Set<String> ordered = new LinkedHashSet<>();
        Set<String> seen = new HashSet<>();
        all.keySet().forEach(id -> visit(id, all, ordered, seen));
        List<Script> list = new ArrayList<>(migrations("core", Path.of("core")));
        seed("core", Path.of("core"), list);
        for (String id : ordered) list.addAll(migrations(id, Path.of("features", id)));
        for (String id : ordered) seed(id, Path.of("features", id), list);
        return list;
    }

    private static List<Script> migrations(String id, Path folder) throws IOException {
        Path dir = folder.resolve("backend/db/migrations");
        if (!Files.isDirectory(dir)) return List.of();
        try (Stream<Path> files = Files.list(dir)) {
            return files.filter(f -> f.toString().endsWith(".sql")).sorted()
                    .map(f -> new Script(id + "/" + f.getFileName().toString().replace(".sql", ""), f)).toList();
        }
    }

    private static void seed(String id, Path folder, List<Script> list) {
        Path file = folder.resolve("backend/db/seed.sql");
        if (Files.exists(file)) list.add(new Script(id + "/seed", file));
    }

    static void run() throws IOException, SQLException {
        String url = setting("DATABASE_URL", "jdbc:postgresql://localhost:5432/app");
        try (Connection db = DriverManager.getConnection(url, setting("DATABASE_USER", "postgres"),
                setting("DATABASE_PASSWORD", "postgres")); var sql = db.createStatement()) {
            // A second run waits here until the first finishes. Released when the connection closes.
            sql.execute("select pg_advisory_lock(hashtext('migrate'))");
            sql.execute("create table if not exists schema_migrations (id text primary key, applied_at timestamptz not null default now())");
            Set<String> applied = new HashSet<>();
            try (var rows = sql.executeQuery("select id from schema_migrations")) {
                while (rows.next()) applied.add(rows.getString(1));
            }
            int count = 0;
            for (Script script : scripts()) {
                if (applied.contains(script.id())) continue;
                db.setAutoCommit(false);
                try (var record = db.prepareStatement("insert into schema_migrations (id) values (?)")) {
                    sql.execute(Files.readString(script.file()));
                    record.setString(1, script.id());
                    record.executeUpdate();
                    db.commit();
                } catch (SQLException error) {
                    db.rollback();
                    throw new SQLException(script.id() + " failed: " + error.getMessage(), error);
                }
                db.setAutoCommit(true);
                System.out.println("applied " + script.id());
                count++;
            }
            System.out.println(count > 0 ? "Done: " + count + " applied." : "Up to date.");
        }
    }
}
