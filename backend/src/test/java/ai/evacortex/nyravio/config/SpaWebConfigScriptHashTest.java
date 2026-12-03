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
package ai.evacortex.nyravio.config;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Base64;
import java.util.List;
import org.junit.jupiter.api.Test;

class SpaWebConfigScriptHashTest {

    @Test
    void hashesInlineScript() {
        String html = "<html><head><script>var x=1;</script></head></html>";
        List<String> hashes = SpaWebConfig.computeScriptHashes(html);
        assertThat(hashes).hasSize(1);
        assertThat(hashes.get(0)).isEqualTo(sha256("var x=1;"));
    }

    @Test
    void hashesMultipleScripts() {
        String html = "<script>a()</script><p>text</p><script>b()</script>";
        List<String> hashes = SpaWebConfig.computeScriptHashes(html);
        assertThat(hashes).hasSize(2);
        assertThat(hashes.get(0)).isEqualTo(sha256("a()"));
        assertThat(hashes.get(1)).isEqualTo(sha256("b()"));
    }

    @Test
    void hashesMultilineScript() {
        String html = "<script>\n  console.log('hello');\n  console.log('world');\n</script>";
        List<String> hashes = SpaWebConfig.computeScriptHashes(html);
        assertThat(hashes).hasSize(1);
        assertThat(hashes.get(0))
                .isEqualTo(sha256("\n  console.log('hello');\n  console.log('world');\n"));
    }

    @Test
    void skipsExternalScripts() {
        String html = "<script src=\"/app.js\"></script><script>inline()</script>";
        List<String> hashes = SpaWebConfig.computeScriptHashes(html);
        assertThat(hashes).hasSize(1);
        assertThat(hashes.get(0)).isEqualTo(sha256("inline()"));
    }

    @Test
    void handlesScriptWithTypeAttribute() {
        String html = "<script type=\"module\">import x from './y';</script>";
        List<String> hashes = SpaWebConfig.computeScriptHashes(html);
        assertThat(hashes).hasSize(1);
        assertThat(hashes.get(0)).isEqualTo(sha256("import x from './y';"));
    }

    @Test
    void returnsEmptyForNoScripts() {
        String html = "<html><body><p>No scripts</p></body></html>";
        List<String> hashes = SpaWebConfig.computeScriptHashes(html);
        assertThat(hashes).isEmpty();
    }

    @Test
    void returnsEmptyForEmptyHtml() {
        assertThat(SpaWebConfig.computeScriptHashes("")).isEmpty();
    }

    // --- Confirmed regression cases (previously failed with regex) ---

    @Test
    void skipsExternalScriptWithSrcAfterType() {
        // The old regex only checked for src= at the start of the attribute
        // block. If type="..." appeared first, the external script was
        // incorrectly matched as inline.
        String html = "<script type=\"text/javascript\" src=\"/foo.js\"> </script>"
                + "<script>inline()</script>";
        List<String> hashes = SpaWebConfig.computeScriptHashes(html);
        assertThat(hashes).hasSize(1);
        assertThat(hashes.get(0)).isEqualTo(sha256("inline()"));
    }

    @Test
    void skipsEmptyExternalScriptBeforeInline() {
        // An empty external script immediately before an inline script.
        // The old regex could merge them or skip the inline one.
        String html = "<script src=\"/lib.js\"></script><script>boot()</script>";
        List<String> hashes = SpaWebConfig.computeScriptHashes(html);
        assertThat(hashes).hasSize(1);
        assertThat(hashes.get(0)).isEqualTo(sha256("boot()"));
    }

    @Test
    void handlesGreaterThanInsideQuotedAttribute() {
        // A > inside a quoted attribute value would prematurely terminate
        // the old regex's opening-tag match, corrupting the hash.
        String html = "<script data-config='a>b'>valid()</script>";
        List<String> hashes = SpaWebConfig.computeScriptHashes(html);
        assertThat(hashes).hasSize(1);
        assertThat(hashes.get(0)).isEqualTo(sha256("valid()"));
    }

    @Test
    void skipsExternalScriptWithMultipleAttributesBeforeSrc() {
        String html = "<script type=\"module\" crossorigin src=\"/app.js\"></script>"
                + "<script>run()</script>";
        List<String> hashes = SpaWebConfig.computeScriptHashes(html);
        assertThat(hashes).hasSize(1);
        assertThat(hashes.get(0)).isEqualTo(sha256("run()"));
    }

    @Test
    void skipsEmptyInlineScript() {
        String html = "<script></script><script>real()</script>";
        List<String> hashes = SpaWebConfig.computeScriptHashes(html);
        assertThat(hashes).hasSize(1);
        assertThat(hashes.get(0)).isEqualTo(sha256("real()"));
    }

    private static String sha256(String content) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] hash = digest.digest(content.getBytes(StandardCharsets.UTF_8));
            return Base64.getEncoder().encodeToString(hash);
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
    }
}
