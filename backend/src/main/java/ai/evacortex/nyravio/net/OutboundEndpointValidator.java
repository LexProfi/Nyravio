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

import java.net.Inet4Address;
import java.net.Inet6Address;
import java.net.InetAddress;
import java.net.URI;
import java.net.UnknownHostException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

/**
 * Validates outbound HTTP endpoints against SSRF-prohibited network ranges.
 *
 * <p>Resolves hostnames via DNS and checks each resolved address against
 * blocked IP ranges (loopback, link-local, site-local, multicast, carrier-grade
 * NAT, unique-local IPv6, documentation ranges). Shared across all HTTP
 * adapters that use admin-configurable URLs.
 */
@Service
public class OutboundEndpointValidator {

    private static final Logger log =
            LoggerFactory.getLogger(OutboundEndpointValidator.class);

    /**
     * Validates an outbound URL. Throws {@link IllegalArgumentException}
     * if the URL resolves to a prohibited network address.
     *
     * @param url the endpoint URL to validate
     * @return the parsed URI
     * @throws IllegalArgumentException if the URL is invalid or resolves
     *         to a blocked address
     */
    public URI validate(String url) {
        return validate(url, false);
    }

    /**
     * Validates an outbound URL with optional private-network access.
     *
     * @param url the endpoint URL to validate
     * @param allowPrivateNetworks if true, skips IP range checks
     *        (explicit admin opt-in for trusted LAN endpoints)
     * @return the parsed URI
     * @throws IllegalArgumentException if the URL is invalid or resolves
     *         to a blocked address
     */
    public URI validate(String url, boolean allowPrivateNetworks) {
        if (url == null || url.isBlank()) {
            throw new IllegalArgumentException(
                    "Outbound endpoint must not be empty");
        }
        URI uri = URI.create(url.strip());
        String scheme = uri.getScheme();
        String host = uri.getHost();

        if (scheme == null
                || !(scheme.equalsIgnoreCase("http")
                        || scheme.equalsIgnoreCase("https"))
                || host == null
                || uri.getRawUserInfo() != null
                || uri.getFragment() != null) {
            throw new IllegalArgumentException(
                    "Invalid outbound endpoint: must use http or https "
                            + "without embedded credentials");
        }

        if (allowPrivateNetworks) {
            return uri;
        }

        try {
            InetAddress[] addresses = InetAddress.getAllByName(host);
            if (addresses.length == 0) {
                throw new IllegalArgumentException(
                        "Outbound host did not resolve");
            }
            for (InetAddress address : addresses) {
                if (isForbiddenAddress(address)) {
                    throw new IllegalArgumentException(
                            "Outbound endpoint resolves to a prohibited "
                                    + "network address");
                }
            }
        } catch (UnknownHostException ex) {
            throw new IllegalArgumentException(
                    "Outbound endpoint hostname could not be resolved", ex);
        }
        return uri;
    }

    /**
     * Non-throwing variant: returns true if the URL passes validation.
     */
    public boolean isSafe(String url) {
        return isSafe(url, false);
    }

    /**
     * Non-throwing variant with private-network toggle.
     */
    public boolean isSafe(String url, boolean allowPrivateNetworks) {
        try {
            validate(url, allowPrivateNetworks);
            return true;
        } catch (Exception e) {
            log.debug("Outbound endpoint rejected: {} — {}", url,
                    e.getMessage());
            return false;
        }
    }

    public record PinnedEndpoint(URI original, InetAddress address) {}

    public PinnedEndpoint validateAndPin(String url) {
        return validateAndPin(url, false);
    }

    public PinnedEndpoint validateAndPin(String url, boolean allowPrivateNetworks) {
        URI uri = validate(url, allowPrivateNetworks);
        if (allowPrivateNetworks) {
            try {
                InetAddress[] addresses = InetAddress.getAllByName(uri.getHost());
                return new PinnedEndpoint(uri, addresses[0]);
            } catch (UnknownHostException e) {
                throw new IllegalArgumentException(
                        "Outbound endpoint hostname could not be resolved", e);
            }
        }
        try {
            InetAddress[] addresses = InetAddress.getAllByName(uri.getHost());
            for (InetAddress addr : addresses) {
                if (!isForbiddenAddress(addr)) {
                    return new PinnedEndpoint(uri, addr);
                }
            }
            throw new IllegalArgumentException(
                    "All resolved addresses are prohibited");
        } catch (UnknownHostException e) {
            throw new IllegalArgumentException(
                    "Outbound endpoint hostname could not be resolved", e);
        }
    }

    public static URI rewriteToIp(URI original, InetAddress address) {
        String host = address.getHostAddress();
        if (address instanceof Inet6Address) {
            host = "[" + host + "]";
        }
        int port = original.getPort();
        String portPart = port > 0 ? ":" + port : "";
        String path = original.getRawPath() != null ? original.getRawPath() : "";
        String query = original.getRawQuery() != null ? "?" + original.getRawQuery() : "";
        return URI.create(original.getScheme() + "://" + host + portPart + path + query);
    }

    public static boolean isForbiddenAddress(InetAddress address) {
        if (address.isAnyLocalAddress()
                || address.isLoopbackAddress()
                || address.isLinkLocalAddress()
                || address.isSiteLocalAddress()
                || address.isMulticastAddress()) {
            return true;
        }
        byte[] raw = address.getAddress();
        if (address instanceof Inet6Address) {
            // fc00::/7 unique-local
            if ((raw[0] & 0xfe) == 0xfc) return true;
            // ::0/128, ::1/128, IPv4-mapped and other exotic ::prefix forms
            if (raw[0] == 0) return true;
            // Teredo tunnel: 2001:0000::/32 — encapsulates IPv4, bypass risk
            if (raw[0] == 0x20 && raw[1] == 0x01
                    && raw[2] == 0x00 && raw[3] == 0x00) return true;
            // 6to4 tunnel: 2002::/16 — embeds arbitrary IPv4 destination
            if (raw[0] == 0x20 && raw[1] == 0x02) return true;
            return false;
        }
        if (address instanceof Inet4Address) {
            int a = raw[0] & 0xff, b = raw[1] & 0xff;
            // 0.x.x.x, 224+, 100.64-127 (CGNAT), 198.18-19 (benchmarking)
            return a == 0 || a >= 224
                    || (a == 100 && b >= 64 && b <= 127)
                    || (a == 198 && (b == 18 || b == 19));
        }
        return true;
    }
}
