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
package ai.evacortex.nyravio.net;

import java.net.InetAddress;
import java.net.UnknownHostException;
import org.apache.hc.client5.http.DnsResolver;

/**
 * Apache HC5 DNS resolver that validates every resolved address against
 * SSRF-prohibited network ranges at resolution time — the same resolution
 * that the HTTP stack will use to connect. This eliminates the TOCTOU gap
 * between a separate validation step and the actual DNS lookup performed
 * by the HTTP client.
 */
final class ValidatingDnsResolver implements DnsResolver {

    private final boolean allowPrivateNetworks;

    ValidatingDnsResolver(boolean allowPrivateNetworks) {
        this.allowPrivateNetworks = allowPrivateNetworks;
    }

    @Override
    public InetAddress[] resolve(String host) throws UnknownHostException {
        InetAddress[] addresses = InetAddress.getAllByName(host);
        if (addresses.length == 0) {
            throw new UnknownHostException(
                    "DNS returned empty result for outbound host");
        }
        if (!allowPrivateNetworks) {
            for (InetAddress address : addresses) {
                if (OutboundEndpointValidator.isForbiddenAddress(address)) {
                    throw new UnknownHostException(
                            "Outbound DNS resolved to prohibited network address");
                }
            }
        }
        return addresses;
    }

    @Override
    public String resolveCanonicalHostname(String host)
            throws UnknownHostException {
        return host;
    }
}
