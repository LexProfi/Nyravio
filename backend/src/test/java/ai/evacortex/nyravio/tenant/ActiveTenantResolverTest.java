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
package ai.evacortex.nyravio.tenant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import ai.evacortex.nyravio.error.TenantResolutionException;
import java.util.Optional;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

class ActiveTenantResolverTest {
    private final TenantRepository tenants = mock(TenantRepository.class);
    private final TenantBinding properties = new TenantBinding(false, "default");
    private final ActiveTenantResolver resolver = new ActiveTenantResolver(properties, tenants);

    @AfterEach
    void clearTenant() {
        TenantContext.clear();
    }

    @Test
    void singleTenantIgnoresBothInputs() {
        var single = new ActiveTenantResolver(new TenantBinding(true, "default"), tenants);
        assertThat(single.fromHeader(null)).isEqualTo("default");
        assertThat(single.fromParameter("invalid/tenant")).isEqualTo("default");
        verifyNoInteractions(tenants);
    }

    @Test
    void distinguishesInvalidHeaderAndParameterBeforeLookup() {
        assertThatThrownBy(() -> resolver.fromHeader(" ")).isInstanceOf(TenantResolutionException.class)
                .hasMessage("Missing X-Tenant-Id header");
        assertThatThrownBy(() -> resolver.fromParameter(null)).hasMessage("Missing tenantId parameter");
        assertThatThrownBy(() -> resolver.fromHeader("a/b")).hasMessage("Invalid X-Tenant-Id format");
        assertThatThrownBy(() -> resolver.fromParameter("a/b")).hasMessage("Invalid tenantId format");
        verifyNoInteractions(tenants);
    }

    @Test
    void onlyReusesTheExactTenantValidatedByTheFilter() throws Exception {
        when(tenants.findByIdAndStatus("one", TenantStatus.ACTIVE)).thenReturn(Optional.of(new Tenant("one", "One")));
        var filter = new TenantFilter(new TenantProperties(false, "default", null), resolver, new tools.jackson.databind.ObjectMapper());
        var request = new MockHttpServletRequest();
        request.addHeader("X-Tenant-Id", "one");
        filter.doFilter(request, new MockHttpServletResponse(), (req, res) -> {
            assertThat(resolver.fromHeader("one")).isEqualTo("one");
            assertThat(resolver.fromParameter("one")).isEqualTo("one");
            assertThatThrownBy(() -> resolver.fromParameter("two")).hasMessage("Tenant not found or not active");
        });
        verify(tenants).findByIdAndStatus("one", TenantStatus.ACTIVE);
        verify(tenants).findByIdAndStatus("two", TenantStatus.ACTIVE);
        assertThat(TenantContext.get()).isNull();
        TenantContext.set("inactive");
        assertThatThrownBy(() -> resolver.fromHeader("inactive")).hasMessage("Tenant not found or not active");
    }
}
