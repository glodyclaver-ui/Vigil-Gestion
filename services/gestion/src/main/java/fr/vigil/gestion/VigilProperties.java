package fr.vigil.gestion;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "vigil")
public record VigilProperties(Auth auth, String auditHmacKey, String licenceKeyB64, String activationHmacKey,
                              String connectorPublicKeyB64, String trustedProxies, String publicUrl,
                              String piecesDir, String clamavHost, String connectorToken, String mailDomain, String internalServiceKey) {
    public record Auth(String issuer, String internalUrl) {}
}
