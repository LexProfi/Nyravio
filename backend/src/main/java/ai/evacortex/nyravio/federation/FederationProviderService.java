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
import ai.evacortex.nyravio.error.ConflictException;
import ai.evacortex.nyravio.identity.Role;
import ai.evacortex.nyravio.tenant.TenantProperties;
import java.time.Instant;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class FederationProviderService {

    private static final Logger log = LoggerFactory.getLogger(FederationProviderService.class);
    private static final String ENTERPRISE_GATE_KEY = "identity.federation.enterprise.enabled";

    private final FederationProviderRepository providerRepository;
    private final AdminConfigRepository adminConfigRepository;
    private final TenantProperties tenantProperties;

    public FederationProviderService(FederationProviderRepository providerRepository,
                                     AdminConfigRepository adminConfigRepository,
                                     TenantProperties tenantProperties) {
        this.providerRepository = providerRepository;
        this.adminConfigRepository = adminConfigRepository;
        this.tenantProperties = tenantProperties;
    }

    public List<FederationProvider> listProviders(String tenantId) {
        return providerRepository.findAllByTenantId(tenantId);
    }

    public List<FederationProvider> listEnabledProviders(String tenantId) {
        List<FederationProvider> providers = providerRepository
                .findAllByTenantIdAndEnabled(tenantId, true);
        boolean enterpriseEnabled = isEnterpriseEnabled(tenantId);
        return providers.stream()
                .filter(p -> p.getProtocol() == FederationProtocol.OIDC || enterpriseEnabled)
                .toList();
    }

    public FederationProvider getProvider(String id, String tenantId) {
        return providerRepository.findByIdAndTenantId(id, tenantId)
                .orElseThrow(FederationProviderNotFoundException::new);
    }

    @Transactional
    public FederationProvider createProvider(String tenantId, FederationProviderRequest request) {
        if (request.protocol() == FederationProtocol.SAML && !isEnterpriseEnabled(tenantId)) {
            throw new FederationEnterpriseGateException();
        }

        if (providerRepository.existsByTenantIdAndProviderName(tenantId, request.providerName())) {
            throw new ConflictException("Provider name already exists for this tenant");
        }

        FederationProvider provider = new FederationProvider(
                tenantId, request.providerName(), request.protocol());
        applyRequest(provider, request);
        FederationProvider saved = providerRepository.save(provider);
        log.info("Federation provider created (id={}, name={}, protocol={}, tenant={})",
                saved.getId(), saved.getProviderName(), saved.getProtocol(), tenantId);
        return saved;
    }

    @Transactional
    public FederationProvider updateProvider(String id, String tenantId,
                                             FederationProviderRequest request) {
        FederationProvider provider = providerRepository.findByIdAndTenantId(id, tenantId)
                .orElseThrow(FederationProviderNotFoundException::new);

        if (provider.getProtocol() == FederationProtocol.SAML && !isEnterpriseEnabled(tenantId)) {
            throw new FederationEnterpriseGateException();
        }

        if (request.providerName() != null && !request.providerName().equals(provider.getProviderName())
                && providerRepository.existsByTenantIdAndProviderName(tenantId, request.providerName())) {
            throw new ConflictException("Provider name already exists for this tenant");
        }

        applyRequest(provider, request);
        provider.setUpdatedAt(Instant.now());
        FederationProvider saved = providerRepository.save(provider);
        log.info("Federation provider updated (id={}, tenant={})", id, tenantId);
        return saved;
    }

    @Transactional
    public void deleteProvider(String id, String tenantId) {
        FederationProvider provider = providerRepository.findByIdAndTenantId(id, tenantId)
                .orElseThrow(FederationProviderNotFoundException::new);
        providerRepository.delete(provider);
        log.info("Federation provider deleted (id={}, tenant={})", id, tenantId);
    }

    private boolean isEnterpriseEnabled(String tenantId) {
        boolean defaultEnabled = !tenantProperties.singleTenant();
        return adminConfigRepository.findByTenantIdAndConfigKey(tenantId, ENTERPRISE_GATE_KEY)
                .map(entry -> "true".equalsIgnoreCase(entry.getConfigValue()))
                .orElse(defaultEnabled);
    }

    private void applyRequest(FederationProvider provider, FederationProviderRequest request) {
        if (request.providerName() != null) provider.setProviderName(request.providerName());
        if (request.enabled() != null) provider.setEnabled(request.enabled());
        if (request.issuerUrl() != null) provider.setIssuerUrl(request.issuerUrl());
        if (request.clientId() != null) provider.setClientId(request.clientId());
        if (request.clientSecretRef() != null) provider.setClientSecretRef(request.clientSecretRef());
        if (request.scopes() != null) provider.setScopes(request.scopes());
        if (request.idpEntityId() != null) provider.setIdpEntityId(request.idpEntityId());
        if (request.idpSsoUrl() != null) provider.setIdpSsoUrl(request.idpSsoUrl());
        if (request.spEntityId() != null) provider.setSpEntityId(request.spEntityId());
        if (request.idpCertificates() != null) provider.setIdpCertificates(request.idpCertificates());
        if (request.emailAttribute() != null) provider.setEmailAttribute(request.emailAttribute());
        if (request.displayNameAttribute() != null) provider.setDisplayNameAttribute(request.displayNameAttribute());
        if (request.roleAttribute() != null) provider.setRoleAttribute(request.roleAttribute());
        if (request.defaultRole() != null) {
            Role parsed;
            try {
                parsed = Role.valueOf(request.defaultRole());
            } catch (IllegalArgumentException e) {
                throw new IllegalArgumentException("Invalid default role: " + request.defaultRole());
            }
            if (parsed == Role.SYSTEM_ADMIN) {
                throw new IllegalArgumentException(
                        "SYSTEM_ADMIN cannot be assigned as default SSO role");
            }
            provider.setDefaultRole(request.defaultRole());
        }
        if (request.jitProvisioning() != null) provider.setJitProvisioning(request.jitProvisioning());
    }
}
