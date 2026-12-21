/*
 * Nyravio — Open-Source AI Workspace
 *
 * Copyright (c) 2026 Aleksandr Listopad.
 * Developed by EvaCortex Lab.
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * You may not use this file except in compliance with the License.
 * You may obtain a copy of the License at:
 *
 *     https://www.apache.org/licenses/LICENSE-2.0
 *
 * SPDX-License-Identifier: Apache-2.0
 */
package ai.evacortex.nyravio.federation;

import ai.evacortex.nyravio.admin.AdminConfigRepository;
import ai.evacortex.nyravio.audit.AuditAction;
import ai.evacortex.nyravio.audit.AuditEntry;
import ai.evacortex.nyravio.audit.AuditResourceType;
import ai.evacortex.nyravio.audit.AuditService;
import ai.evacortex.nyravio.identity.CsrfTokenService;
import ai.evacortex.nyravio.identity.IdentityProperties;
import ai.evacortex.nyravio.identity.LoginResponse;
import ai.evacortex.nyravio.identity.SessionService;
import ai.evacortex.nyravio.identity.TokenPair;
import ai.evacortex.nyravio.identity.TokenService;
import ai.evacortex.nyravio.identity.User;
import ai.evacortex.nyravio.identity.UserRepository;
import ai.evacortex.nyravio.tenant.TenantProperties;
import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.security.cert.CertificateFactory;
import java.security.cert.X509Certificate;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.UUID;
import org.opensaml.core.xml.XMLObject;
import org.opensaml.core.xml.config.XMLObjectProviderRegistrySupport;
import org.opensaml.core.xml.io.Unmarshaller;
import org.opensaml.core.xml.io.UnmarshallerFactory;
import org.opensaml.saml.saml2.core.Assertion;
import org.opensaml.saml.saml2.core.Attribute;
import org.opensaml.saml.saml2.core.AttributeStatement;
import org.opensaml.saml.saml2.core.AuthnStatement;
import org.opensaml.saml.saml2.core.Conditions;
import org.opensaml.saml.saml2.core.NameID;
import org.opensaml.saml.saml2.core.Response;
import org.opensaml.saml.saml2.core.SubjectConfirmation;
import org.opensaml.saml.saml2.core.SubjectConfirmationData;
import org.opensaml.security.credential.BasicCredential;
import org.opensaml.xmlsec.signature.Signature;
import org.opensaml.xmlsec.signature.support.SignatureValidator;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.security.saml2.core.OpenSamlInitializationService;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.w3c.dom.Document;
import org.w3c.dom.Element;

@Service
public class SamlService {
    // Class initialization makes concurrent Spring contexts wait for the registry to be ready.
    static {
        OpenSamlInitializationService.initialize();
    }

    private static final Logger log = LoggerFactory.getLogger(SamlService.class);
    private static final String ENTERPRISE_GATE_KEY = "identity.federation.enterprise.enabled";

    private final FederationProviderRepository providerRepository;
    private final SsoStateRepository stateRepository;
    private final JitProvisioningService jitService;
    private final TokenService tokenService;
    private final SessionService sessionService;
    private final AuditService auditService;
    private final AdminConfigRepository adminConfigRepository;
    private final FederationProperties federationProperties;
    private final IdentityProperties identityProperties;
    private final UserRepository userRepository;
    private final TenantProperties tenantProperties;
    private final CsrfTokenService csrfTokenService;

    public SamlService(FederationProviderRepository providerRepository,
                       SsoStateRepository stateRepository,
                       JitProvisioningService jitService,
                       TokenService tokenService,
                       SessionService sessionService,
                       AuditService auditService,
                       AdminConfigRepository adminConfigRepository,
                       FederationProperties federationProperties,
                       IdentityProperties identityProperties,
                       UserRepository userRepository,
                       TenantProperties tenantProperties,
                       CsrfTokenService csrfTokenService) {
        this.providerRepository = providerRepository;
        this.stateRepository = stateRepository;
        this.jitService = jitService;
        this.tokenService = tokenService;
        this.sessionService = sessionService;
        this.auditService = auditService;
        this.adminConfigRepository = adminConfigRepository;
        this.federationProperties = federationProperties;
        this.identityProperties = identityProperties;
        this.userRepository = userRepository;
        this.tenantProperties = tenantProperties;
        this.csrfTokenService = csrfTokenService;
    }

    public void requireEnterprise(String tenantId) {
        boolean defaultEnabled = !tenantProperties.singleTenant();
        boolean enabled = adminConfigRepository.findByTenantIdAndConfigKey(tenantId, ENTERPRISE_GATE_KEY)
                .map(entry -> "true".equalsIgnoreCase(entry.getConfigValue()))
                .orElse(defaultEnabled);
        if (!enabled) {
            throw new FederationEnterpriseGateException();
        }
    }

    @Transactional
    public SamlLoginRedirect initiateLogin(String providerId, String tenantId) {
        requireEnterprise(tenantId);

        FederationProvider provider = providerRepository.findByIdAndTenantId(providerId, tenantId)
                .filter(FederationProvider::isEnabled)
                .filter(p -> p.getProtocol() == FederationProtocol.SAML)
                .orElseThrow(FederationProviderNotFoundException::new);

        Instant expiresAt = Instant.now().plusSeconds(federationProperties.ssoStateTtlSeconds());
        SsoState state = new SsoState(tenantId, providerId, FederationProtocol.SAML, expiresAt);
        String authnRequestId = "_" + UUID.randomUUID();
        state.setAuthnRequestId(authnRequestId);
        stateRepository.save(state);

        String samlRequest = buildAuthnRequest(provider, authnRequestId);

        String redirectUrl = provider.getIdpSsoUrl()
                + "?SAMLRequest=" + java.net.URLEncoder.encode(samlRequest, StandardCharsets.UTF_8)
                + "&RelayState=" + java.net.URLEncoder.encode(state.getId(), StandardCharsets.UTF_8);

        log.info("SAML AuthnRequest generated (provider={}, tenant={})",
                provider.getProviderName(), tenantId);
        return new SamlLoginRedirect(redirectUrl);
    }

    @Transactional
    public String processAcsResponse(String samlResponseBase64, String relayState, String sourceAddress) {
        SsoState state = stateRepository.findById(relayState)
                .orElseThrow(InvalidSsoStateException::new);

        if (state.isExpired()) {
            stateRepository.delete(state);
            throw new InvalidSsoStateException();
        }

        if (state.getProtocol() != FederationProtocol.SAML) {
            throw new InvalidSsoStateException();
        }

        if (state.getUserId() != null) {
            throw new InvalidSsoStateException();
        }

        requireEnterprise(state.getTenantId());

        FederationProvider provider = providerRepository
                .findByIdAndTenantId(state.getProviderId(), state.getTenantId())
                .filter(FederationProvider::isEnabled)
                .orElseThrow(FederationProviderNotFoundException::new);

        Response samlResponse = parseSamlResponse(samlResponseBase64);

        if (state.getAuthnRequestId() != null) {
            String inResponseTo = samlResponse.getInResponseTo();
            if (inResponseTo == null || !inResponseTo.equals(state.getAuthnRequestId())) {
                throw new SsoAuthenticationException("SAML InResponseTo mismatch");
            }
        }

        validateSamlSignature(samlResponse, provider);

        Assertion assertion = extractAssertion(samlResponse);
        validateAssertionTimeBounds(assertion);
        String email = extractEmail(assertion, provider);
        String displayName = extractAttribute(assertion, provider.getDisplayNameAttribute());

        if (email == null || email.isBlank()) {
            throw new SsoAuthenticationException("Email not found in SAML assertion");
        }

        String sessionIndex = extractSessionIndex(assertion);

        User user = jitService.provisionOrMatch(email, displayName, state.getTenantId(), provider);

        int claimed = stateRepository.claimForUser(state.getId(), user.getId(), sessionIndex);
        if (claimed == 0) {
            throw new InvalidSsoStateException();
        }

        log.info("SAML assertion validated (userId={}, provider={}, tenant={})",
                user.getId(), provider.getProviderName(), state.getTenantId());

        return federationProperties.frontendCallbackUrl() + "?ssoExchange=" + state.getId();
    }

    @Transactional
    public LoginResponse exchange(String exchangeId, String sourceAddress) {
        SsoState state = stateRepository.findById(exchangeId)
                .orElseThrow(InvalidSsoStateException::new);

        if (state.isExpired() || state.getUserId() == null) {
            stateRepository.delete(state);
            throw new InvalidSsoStateException();
        }

        if (state.getProtocol() != FederationProtocol.SAML) {
            throw new InvalidSsoStateException();
        }

        requireEnterprise(state.getTenantId());

        int consumed = stateRepository.consumeById(exchangeId);
        if (consumed == 0) {
            throw new InvalidSsoStateException();
        }

        FederationProvider provider = providerRepository
                .findByIdAndTenantId(state.getProviderId(), state.getTenantId())
                .filter(FederationProvider::isEnabled)
                .orElseThrow(FederationProviderNotFoundException::new);

        User user = userRepository.findById(state.getUserId())
                .filter(User::isEnabled)
                .filter(u -> state.getTenantId().equals(u.getTenantId()))
                .orElseThrow(() -> new SsoAuthenticationException("User account not available"));

        String sessionIndex = state.getNonce();

        String sessionId = UUID.randomUUID().toString();
        TokenPair tokens = tokenService.issueTokens(user.getId(), user.getTenantId(), user.getRole(), user.getSecurityEpoch(), sessionId);
        sessionService.createSession(sessionId, user.getId(), user.getTenantId(),
                tokens.refreshJti(), tokens.accessJti(), null, sourceAddress, tokens.refreshExpiresAt());

        String idpIdentifier = provider.getIdpEntityId() != null
                ? provider.getIdpEntityId() : provider.getProviderName();
        auditService.record(AuditEntry.builder(user.getTenantId(), AuditAction.SSO_LOGGED_IN,
                        AuditResourceType.USER)
                .actorId(user.getId())
                .resourceId(user.getId())
                .sourceAddress(sourceAddress)
                .details("{\"provider\":\"" + escapeJson(provider.getProviderName())
                        + "\",\"protocol\":\"SAML\""
                        + ",\"idpIdentifier\":\"" + escapeJson(idpIdentifier) + "\""
                        + (sessionIndex != null ? ",\"sessionIndex\":\"" + escapeJson(sessionIndex) + "\"" : "")
                        + "}")
                .build());

        log.info("SAML exchange completed (userId={}, provider={}, tenant={})",
                user.getId(), provider.getProviderName(), user.getTenantId());

        String avatarUrl = user.getAvatarFileId() != null
                ? "/api/files/" + user.getAvatarFileId() + "/content" : null;
        return new LoginResponse(tokens.accessToken(), tokens.refreshToken(), tokens.expiresIn(),
                user.getId(), user.getDisplayName(), user.getRole().name(), avatarUrl,
                null, csrfTokenService.generate(sessionId));
    }

    private String buildAuthnRequest(FederationProvider provider, String requestId) {
        String spEntityId = provider.getSpEntityId() != null
                ? provider.getSpEntityId() : "nyravio";
        String xml = "<samlp:AuthnRequest xmlns:samlp=\"urn:oasis:names:tc:SAML:2.0:protocol\" "
                + "xmlns:saml=\"urn:oasis:names:tc:SAML:2.0:assertion\" "
                + "ID=\"" + requestId + "\" "
                + "Version=\"2.0\" "
                + "IssueInstant=\"" + Instant.now().toString() + "\" "
                + "Destination=\"" + escapeXmlAttr(provider.getIdpSsoUrl()) + "\" "
                + "ProtocolBinding=\"urn:oasis:names:tc:SAML:2.0:bindings:HTTP-POST\">"
                + "<saml:Issuer>" + escapeXmlText(spEntityId) + "</saml:Issuer>"
                + "</samlp:AuthnRequest>";

        java.io.ByteArrayOutputStream baos = new java.io.ByteArrayOutputStream();
        try (java.util.zip.DeflaterOutputStream deflater =
                     new java.util.zip.DeflaterOutputStream(baos,
                             new java.util.zip.Deflater(java.util.zip.Deflater.DEFAULT_COMPRESSION, true))) {
            deflater.write(xml.getBytes(StandardCharsets.UTF_8));
        } catch (java.io.IOException e) {
            throw new IllegalStateException("Failed to deflate AuthnRequest", e);
        }
        return Base64.getEncoder().encodeToString(baos.toByteArray());
    }

    private Response parseSamlResponse(String samlResponseBase64) {
        try {
            byte[] decoded = Base64.getDecoder().decode(samlResponseBase64);
            javax.xml.parsers.DocumentBuilderFactory dbf =
                    javax.xml.parsers.DocumentBuilderFactory.newInstance();
            dbf.setNamespaceAware(true);
            dbf.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
            dbf.setFeature("http://xml.org/sax/features/external-general-entities", false);
            dbf.setFeature("http://xml.org/sax/features/external-parameter-entities", false);
            Document doc = dbf.newDocumentBuilder()
                    .parse(new ByteArrayInputStream(decoded));
            Element root = doc.getDocumentElement();

            UnmarshallerFactory unmarshallerFactory =
                    XMLObjectProviderRegistrySupport.getUnmarshallerFactory();
            Unmarshaller unmarshaller = unmarshallerFactory.getUnmarshaller(root);
            if (unmarshaller == null) {
                throw new SsoAuthenticationException("Cannot unmarshal SAML response");
            }
            XMLObject xmlObject = unmarshaller.unmarshall(root);
            if (!(xmlObject instanceof Response response)) {
                throw new SsoAuthenticationException("Invalid SAML response type");
            }
            return response;
        } catch (SsoAuthenticationException e) {
            throw e;
        } catch (Exception e) {
            log.debug("SAML response parsing failed: {}", e.getMessage());
            throw new SsoAuthenticationException("Failed to parse SAML response");
        }
    }

    private void validateSamlSignature(Response response, FederationProvider provider) {
        Signature signature = response.getSignature();
        if (signature == null) {
            List<Assertion> assertions = response.getAssertions();
            if (!assertions.isEmpty()) {
                signature = assertions.getFirst().getSignature();
            }
        }

        if (signature == null) {
            throw new SsoAuthenticationException("SAML response has no signature");
        }

        List<X509Certificate> certificates = parseCertificates(provider.getIdpCertificates());
        if (certificates.isEmpty()) {
            throw new SsoAuthenticationException("No IdP certificates configured");
        }

        boolean valid = false;
        for (X509Certificate cert : certificates) {
            try {
                BasicCredential credential = new BasicCredential(cert.getPublicKey());
                SignatureValidator.validate(signature, credential);
                valid = true;
                break;
            } catch (Exception e) {
                log.debug("SAML signature validation attempt failed: {}", e.getMessage());
            }
        }

        if (!valid) {
            throw new SsoAuthenticationException("SAML response signature validation failed");
        }
    }

    private Assertion extractAssertion(Response response) {
        List<Assertion> assertions = response.getAssertions();
        if (assertions.isEmpty()) {
            throw new SsoAuthenticationException("No assertions in SAML response");
        }
        return assertions.getFirst();
    }

    private void validateAssertionTimeBounds(Assertion assertion) {
        Conditions conditions = assertion.getConditions();
        if (conditions != null) {
            Instant notOnOrAfter = conditions.getNotOnOrAfter();
            if (notOnOrAfter != null && Instant.now().isAfter(notOnOrAfter)) {
                throw new SsoAuthenticationException("SAML assertion has expired (Conditions NotOnOrAfter)");
            }
        }
        if (assertion.getSubject() != null) {
            for (SubjectConfirmation sc : assertion.getSubject().getSubjectConfirmations()) {
                SubjectConfirmationData scd = sc.getSubjectConfirmationData();
                if (scd != null && scd.getNotOnOrAfter() != null
                        && Instant.now().isAfter(scd.getNotOnOrAfter())) {
                    throw new SsoAuthenticationException(
                            "SAML subject confirmation has expired (SubjectConfirmationData NotOnOrAfter)");
                }
            }
        }
    }

    private String extractEmail(Assertion assertion, FederationProvider provider) {
        String emailAttr = provider.getEmailAttribute();
        String fromAttribute = extractAttribute(assertion, emailAttr);
        if (fromAttribute != null) {
            return fromAttribute;
        }
        NameID nameID = assertion.getSubject() != null ? assertion.getSubject().getNameID() : null;
        if (nameID != null && nameID.getValue() != null && nameID.getValue().contains("@")) {
            return nameID.getValue();
        }
        return null;
    }

    private String extractAttribute(Assertion assertion, String attributeName) {
        if (attributeName == null) {
            return null;
        }
        for (AttributeStatement stmt : assertion.getAttributeStatements()) {
            for (Attribute attr : stmt.getAttributes()) {
                if (attributeName.equals(attr.getName())
                        || attributeName.equals(attr.getFriendlyName())) {
                    List<XMLObject> values = attr.getAttributeValues();
                    if (!values.isEmpty() && values.getFirst().getDOM() != null) {
                        return values.getFirst().getDOM().getTextContent();
                    }
                }
            }
        }
        return null;
    }

    private String extractSessionIndex(Assertion assertion) {
        List<AuthnStatement> authnStatements = assertion.getAuthnStatements();
        if (!authnStatements.isEmpty()) {
            return authnStatements.getFirst().getSessionIndex();
        }
        return null;
    }

    private List<X509Certificate> parseCertificates(String pemCertificates) {
        List<X509Certificate> certs = new ArrayList<>();
        if (pemCertificates == null || pemCertificates.isBlank()) {
            return certs;
        }
        try {
            CertificateFactory cf = CertificateFactory.getInstance("X.509");
            String[] parts = pemCertificates.split("-----END CERTIFICATE-----");
            for (String part : parts) {
                String trimmed = part.replaceAll("-----BEGIN CERTIFICATE-----", "")
                        .replaceAll("\\s", "");
                if (!trimmed.isEmpty()) {
                    byte[] decoded = Base64.getDecoder().decode(trimmed);
                    certs.add((X509Certificate) cf.generateCertificate(
                            new ByteArrayInputStream(decoded)));
                }
            }
        } catch (Exception e) {
            log.warn("Failed to parse IdP certificates: {}", e.getMessage());
        }
        return certs;
    }

    private static String escapeJson(String value) {
        if (value == null) return "";
        StringBuilder sb = new StringBuilder(value.length());
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            switch (c) {
                case '"' -> sb.append("\\\"");
                case '\\' -> sb.append("\\\\");
                case '\n' -> sb.append("\\n");
                case '\r' -> sb.append("\\r");
                case '\t' -> sb.append("\\t");
                case '\b' -> sb.append("\\b");
                case '\f' -> sb.append("\\f");
                default -> {
                    if (c < 0x20) {
                        sb.append(String.format("\\u%04x", (int) c));
                    } else {
                        sb.append(c);
                    }
                }
            }
        }
        return sb.toString();
    }

    private static String escapeXmlAttr(String value) {
        if (value == null) return "";
        return value.replace("&", "&amp;").replace("\"", "&quot;")
                .replace("<", "&lt;").replace(">", "&gt;");
    }

    private static String escapeXmlText(String value) {
        if (value == null) return "";
        return value.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
    }

    public record SamlLoginRedirect(String redirectUrl) {}
}
