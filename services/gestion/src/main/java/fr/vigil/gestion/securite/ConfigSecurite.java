package fr.vigil.gestion.securite;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.header.writers.ReferrerPolicyHeaderWriter;

/**
 * Pas de session serveur, pas de cookie : le jeton d'accès arrive dans l'en-tête Authorization
 * (jamais envoyé automatiquement par le navigateur, donc pas de CSRF possible ici ; le cookie de
 * renouvellement appartient à Vigil Sécurité, en SameSite=Strict).
 * Le contrôle des droits est fait par {@link Acces} dans CHAQUE contrôleur, à chaque requête.
 */
@Configuration
public class ConfigSecurite {
    @Bean
    SecurityFilterChain chaine(HttpSecurity http) throws Exception {
        http.csrf(c -> c.disable())
            .sessionManagement(s -> s.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
            .httpBasic(b -> b.disable())
            .formLogin(f -> f.disable())
            .logout(l -> l.disable())
            .requestCache(r -> r.disable())
            .anonymous(a -> {})
            .authorizeHttpRequests(a -> a
                    .requestMatchers("/gestion/interne/**").permitAll()     // jeton du connecteur, vérifié par le contrôleur
                    .requestMatchers("/gestion/**").permitAll()             // droits vérifiés par Acces dans chaque contrôleur
                    .anyRequest().denyAll())
            .headers(h -> h
                    .contentTypeOptions(c -> {})
                    .frameOptions(f -> f.deny())
                    .httpStrictTransportSecurity(s -> s.includeSubDomains(true).maxAgeInSeconds(63072000).preload(true))
                    .referrerPolicy(r -> r.policy(ReferrerPolicyHeaderWriter.ReferrerPolicy.NO_REFERRER))
                    .contentSecurityPolicy(c -> c.policyDirectives("default-src 'none'; frame-ancestors 'none'"))
                    .cacheControl(c -> {}));
        return http.build();
    }
}
