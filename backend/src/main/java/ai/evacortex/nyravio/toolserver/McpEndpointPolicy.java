/*
 * Nyravio — Open-Source AI Workspace
 * Copyright (c) 2026 Aleksandr Listopad. Developed by EvaCortex Lab.
 * SPDX-License-Identifier: Apache-2.0
 */
package ai.evacortex.nyravio.toolserver;

import java.net.Inet4Address;
import java.net.Inet6Address;
import java.net.InetAddress;
import java.net.URI;
import java.net.UnknownHostException;

/** Guarded outgoing MCP destination policy; additional network firewall rules are recommended. */
final class McpEndpointPolicy {
    private McpEndpointPolicy() {}

    static URI validate(String endpoint, boolean allowPrivateNetworks) {
        if (endpoint == null || endpoint.isBlank()) {
            throw new IllegalArgumentException("MCP endpoint must not be empty");
        }
        URI uri = URI.create(endpoint.strip());
        String scheme = uri.getScheme();
        String host = uri.getHost();
        if (scheme == null || !(scheme.equalsIgnoreCase("http")
                || scheme.equalsIgnoreCase("https")) || host == null
                || uri.getRawUserInfo() != null || uri.getFragment() != null) {
            throw new IllegalArgumentException("Invalid MCP endpoint: must use http or https without credentials");
        }
        if (!allowPrivateNetworks && !scheme.equalsIgnoreCase("https")) {
            throw new IllegalArgumentException(
                    "MCP endpoints require HTTPS unless private network mode is enabled");
        }
        if (allowPrivateNetworks) {
            return uri; // explicit administrator opt-in for trusted LAN MCP providers
        }
        try {
            InetAddress[] addresses = InetAddress.getAllByName(host);
            if (addresses.length == 0) {
                throw new IllegalArgumentException("MCP host did not resolve");
            }
            for (InetAddress address : addresses) {
                if (isForbiddenAddress(address)) {
                    throw new IllegalArgumentException("MCP endpoint resolves to a prohibited network");
                }
            }
        } catch (UnknownHostException ex) {
            throw new IllegalArgumentException("MCP endpoint hostname could not be resolved", ex);
        }
        return uri;
    }

    static boolean isForbiddenAddress(InetAddress address) {
        if (address.isAnyLocalAddress() || address.isLoopbackAddress()
                || address.isLinkLocalAddress() || address.isSiteLocalAddress()
                || address.isMulticastAddress()) {
            return true;
        }
        byte[] raw = address.getAddress();
        if (address instanceof Inet6Address) {
            // fc00::/7 unique-local plus IPv4-mapped and other exotic address forms.
            return (raw[0] & 0xfe) == 0xfc || raw[0] == 0;
        }
        if (address instanceof Inet4Address) {
            int a = raw[0] & 0xff, b = raw[1] & 0xff;
            return a == 0 || a >= 224 || (a == 100 && b >= 64 && b <= 127)
                    || (a == 198 && (b == 18 || b == 19));
        }
        return true;
    }
}
