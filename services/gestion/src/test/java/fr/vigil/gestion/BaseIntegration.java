package fr.vigil.gestion;

import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.util.Base64;
import java.util.List;
import java.util.Set;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.http.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.mysql.MySQLContainer;
import org.testcontainers.utility.MountableFile;

/**
 * Vraie base MySQL 8.4 (Testcontainers), vrai Redis, Vigil Sécurité simulé. Le schéma est posé par Flyway
 * avec le compte propriétaire ; l'application tourne avec le compte applicatif aux droits restreints,
 * comme en production.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
public abstract class BaseIntegration {
    static final MySQLContainer MYSQL = new MySQLContainer("mysql:8.4").withDatabaseName("vigil_gestion").withUsername("root").withPassword("racine-test")
            .withCopyFileToContainer(MountableFile.forClasspathResource("init-app-user.sql"), "/docker-entrypoint-initdb.d/00-app.sql");
    static final GenericContainer<?> REDIS = new GenericContainer<>("redis:7-alpine").withExposedPorts(6379);
    static final FauxVigil VIGIL;
    static final KeyPair CONNECTEUR;
    public static final String JETON_CONNECTEUR = "jeton-connecteur-de-test-0123456789abcdef";

    static {
        MYSQL.start();
        REDIS.start();
        try {
            VIGIL = new FauxVigil();
            CONNECTEUR = KeyPairGenerator.getInstance("X25519").generateKeyPair();
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    @DynamicPropertySource
    static void proprietes(DynamicPropertyRegistry r) {
        r.add("spring.datasource.url", () -> MYSQL.getJdbcUrl() + "?sslMode=DISABLED&allowPublicKeyRetrieval=true");
        r.add("spring.datasource.username", () -> "gestion_app");
        r.add("spring.datasource.password", () -> "mot-de-passe-de-test-seulement");
        r.add("spring.flyway.enabled", () -> "true");
        r.add("spring.flyway.url", () -> MYSQL.getJdbcUrl() + "?sslMode=DISABLED&allowPublicKeyRetrieval=true");
        r.add("spring.flyway.locations", () -> "classpath:db/migration,classpath:db/demo");
        r.add("spring.flyway.user", () -> "root");
        r.add("spring.flyway.password", () -> "racine-test");
        r.add("spring.data.redis.url", () -> "redis://" + REDIS.getHost() + ":" + REDIS.getMappedPort(6379) + "/0");
        r.add("vigil.auth.issuer", () -> FauxVigil.EMETTEUR);
        r.add("vigil.auth.internal-url", VIGIL::url);
        r.add("vigil.audit-hmac-key", () -> "cle-journal-de-test-0123456789abcdef0123456789");
        r.add("vigil.licence-key-b64", () -> Base64.getEncoder().encodeToString(new byte[32]));
        r.add("vigil.activation-hmac-key", () -> "cle-activation-de-test-0123456789abcdef0123");
        r.add("vigil.connector-public-key-b64", () -> Base64.getEncoder().encodeToString(("-----BEGIN PUBLIC KEY-----\n"
                + Base64.getEncoder().encodeToString(CONNECTEUR.getPublic().getEncoded()) + "\n-----END PUBLIC KEY-----\n").getBytes()));
        r.add("vigil.connector-token", () -> JETON_CONNECTEUR);
        r.add("vigil.internal-service-key", () -> VIGIL.cleInterne);
        r.add("vigil.pieces-dir", () -> System.getProperty("java.io.tmpdir") + "/vigil-pieces-test");
        r.add("vigil.public-url", () -> "https://gestion.test");
    }

    @Autowired protected TestRestTemplate http;
    @Autowired protected JdbcTemplate jdbc;

    /** Racine MySQL, pour vérifier ce que le compte applicatif ne peut PAS faire, ou simuler une attaque. */
    protected JdbcTemplate racine() {
        var ds = new org.springframework.jdbc.datasource.DriverManagerDataSource(MYSQL.getJdbcUrl() + "?sslMode=DISABLED&allowPublicKeyRetrieval=true",
                "root", "racine-test");
        return new JdbcTemplate(ds);
    }

    protected static final Set<String> TOUT = Set.of("moi:read", "tickets:open", "parc:read", "parc:write", "parc:dispose", "lic:read", "lic:write",
            "lic:reveal", "tickets:read", "tickets:work", "personnes:read", "personnes:write", "acces:request", "acces:validate", "acces:approve",
            "acces:read", "profils:write", "profils:validate", "revue:decide", "revue:manage", "gestion:audit");

    protected String jeton(String sub, String email, List<String> roles, Set<String> perms) throws Exception {
        return VIGIL.connecter(sub, email, roles, perms, List.of("pwd", "otp", "webauthn"));
    }

    protected <T> ResponseEntity<T> appel(HttpMethod m, String url, String jeton, Object corps, Class<T> type, String... entetes) {
        HttpHeaders h = new HttpHeaders();
        if (jeton != null) h.setBearerAuth(jeton);
        h.setContentType(MediaType.APPLICATION_JSON);
        for (int i = 0; i + 1 < entetes.length; i += 2) h.add(entetes[i], entetes[i + 1]);
        return http.exchange(url, m, new HttpEntity<>(corps, h), type);
    }
}
