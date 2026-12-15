package fr.vigil.gestion;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;
import org.springframework.scheduling.annotation.EnableScheduling;

/** Vigil Gestion : parc informatique, licences, support et accès des employés. */
@SpringBootApplication
@ConfigurationPropertiesScan
@EnableScheduling
public class GestionApplication {
    public static void main(String[] args) {
        java.util.TimeZone.setDefault(java.util.TimeZone.getTimeZone("UTC"));   // dates en UTC partout
        SpringApplication.run(GestionApplication.class, args);
    }
}
