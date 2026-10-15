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
package ai.evacortex.nyravio.startup;

import java.net.InetAddress;
import java.net.UnknownHostException;
import java.util.ArrayList;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public final class NetworkAllowlistChecker {

    private static final Logger log = LoggerFactory.getLogger(NetworkAllowlistChecker.class);
    private static final int BITS_PER_BYTE = 8;

    private final List<AllowlistEntry> entries;

    public NetworkAllowlistChecker(List<String> allowlist) {
        this.entries = new ArrayList<>(allowlist.size());
        for (String entry : allowlist) {
            this.entries.add(parse(entry));
        }
    }

    public boolean isAllowed(String remoteAddr) {
        if (remoteAddr == null || remoteAddr.isEmpty()) {
            return false;
        }
        try {
            InetAddress addr = InetAddress.getByName(remoteAddr);
            byte[] addrBytes = addr.getAddress();
            for (AllowlistEntry entry : entries) {
                if (entry.matches(addrBytes)) {
                    return true;
                }
            }
        } catch (UnknownHostException e) {
            log.warn("Cannot resolve remote address for allowlist check: {}", remoteAddr);
            return false;
        }
        return false;
    }

    private static AllowlistEntry parse(String entry) {
        int cidrSeparator = entry.indexOf('/');
        if (cidrSeparator >= 0) {
            String address = entry.substring(0, cidrSeparator);
            int prefixLength = Integer.parseInt(entry.substring(cidrSeparator + 1));
            byte[] network = resolveAddress(address);
            int maxPrefix = network.length * BITS_PER_BYTE;
            if (prefixLength < 1 || prefixLength > maxPrefix) {
                throw new IllegalArgumentException(
                        "Invalid CIDR prefix length " + prefixLength
                                + " for address " + address + " (must be 1-" + maxPrefix + ")");
            }
            return new CidrEntry(network, prefixLength);
        }
        return new ExactEntry(resolveAddress(entry));
    }

    private static byte[] resolveAddress(String address) {
        try {
            return InetAddress.getByName(address).getAddress();
        } catch (UnknownHostException e) {
            throw new IllegalArgumentException("Invalid address in network allowlist: " + address, e);
        }
    }

    private sealed interface AllowlistEntry {
        boolean matches(byte[] address);
    }

    private record ExactEntry(byte[] allowed) implements AllowlistEntry {
        @Override
        public boolean matches(byte[] address) {
            if (allowed.length != address.length) {
                return false;
            }
            for (int i = 0; i < allowed.length; i++) {
                if (allowed[i] != address[i]) {
                    return false;
                }
            }
            return true;
        }
    }

    private record CidrEntry(byte[] network, int prefixLength) implements AllowlistEntry {
        @Override
        public boolean matches(byte[] address) {
            if (network.length != address.length) {
                return false;
            }
            int fullBytes = prefixLength / BITS_PER_BYTE;
            int remainingBits = prefixLength % BITS_PER_BYTE;

            for (int i = 0; i < fullBytes; i++) {
                if (network[i] != address[i]) {
                    return false;
                }
            }
            if (remainingBits > 0 && fullBytes < network.length) {
                int mask = (0xFF << (BITS_PER_BYTE - remainingBits)) & 0xFF;
                if ((network[fullBytes] & mask) != (address[fullBytes] & mask)) {
                    return false;
                }
            }
            return true;
        }
    }
}
