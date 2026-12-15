package fr.vigil.gestion;

import java.util.Map;
import org.flywaydb.core.Flyway;

/**
 * Conteneur de migration (lancé une fois, avant l'application) : pose ou met à jour le schéma avec le
 * compte PROPRIÉTAIRE, puis accorde au compte applicatif le strict nécessaire (afterMigrate.sql).
 * L'application, elle, ne tourne qu'avec le compte applicatif : elle ne peut ni créer ni supprimer de table.
 */
public final class Migration {
    private Migration() {}

    private static String env(String nom) {
        String v = System.getenv(nom);
        if (v == null || v.isBlank()) throw new IllegalStateException("Variable " + nom + " manquante.");
        return v;
    }

    public static void main(String[] args) {
        var r = Flyway.configure()
                .dataSource(env("MIGRATION_DATABASE_URL"), env("MIGRATION_DATABASE_USER"), env("MIGRATION_DATABASE_PASSWORD"))
                .locations(System.getenv().getOrDefault("FLYWAY_LOCATIONS", "classpath:db/migration").split(","))
                .placeholders(Map.of("app_user", System.getenv().getOrDefault("DATABASE_APP_USER", "gestion_app")))
                .connectRetries(30)
                .load()
                .migrate();
        System.out.println("Migration terminée : " + r.migrationsExecuted + " script(s) appliqué(s), schéma en version " + r.targetSchemaVersion + ".");
    }
}
