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
package ai.evacortex.nyravio.llm;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.util.Base64;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/** Per-admission key. Only the public answer prefix reaches this accumulator. */
public final class PartialReceipt {
    private final Mac prefix;
    private int characters;
    private final java.util.Map<String, Integer> citationStarts = new java.util.HashMap<>();

    // Receipts cover whole deltas. The first delta following a new citation
    // checkpoint contains the complete verified link, never just its opening.
    public String checkpoint(ResponseProvenance.Snapshot snapshot) {
        for (var doc : snapshot.references().documents()) {
            if (doc.cited()) citationStarts.putIfAbsent(doc.chunk(), characters);
        }
        return ResponseProvenance.checkpoint(snapshot, citationStarts);
    }

    PartialReceipt(byte[] key, int parentRevision) {
        try {
            prefix = Mac.getInstance("HmacSHA256");
            prefix.init(new SecretKeySpec(key, "HmacSHA256"));
            prefix.update((parentRevision + ":").getBytes(StandardCharsets.UTF_8));
        } catch (GeneralSecurityException unavailable) {
            throw new IllegalStateException(unavailable);
        }
    }

    public String append(String text) {
        characters += text.length();
        prefix.update(text.getBytes(StandardCharsets.UTF_8));
        try {
            return Base64.getUrlEncoder().withoutPadding().encodeToString(((Mac) prefix.clone()).doFinal());
        } catch (CloneNotSupportedException unsupported) {
            return null;
        }
    }

    boolean verifies(String text, String receipt) {
        String expected = append(text);
        return expected != null && receipt != null && MessageDigest.isEqual(
                expected.getBytes(StandardCharsets.UTF_8), receipt.getBytes(StandardCharsets.UTF_8));
    }
}
