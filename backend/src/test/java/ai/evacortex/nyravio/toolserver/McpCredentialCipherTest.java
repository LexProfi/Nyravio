/* Nyravio — Open-Source AI Workspace. SPDX-License-Identifier: Apache-2.0 */
package ai.evacortex.nyravio.toolserver;

import static org.assertj.core.api.Assertions.*;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import org.junit.jupiter.api.Test;

class McpCredentialCipherTest {
    private static String config(int seed) {
        byte[] bytes = new byte[32];
        java.util.Arrays.fill(bytes, (byte) seed);
        return "active=" + Base64.getEncoder().encodeToString(bytes);
    }

    @Test
    void encryptRoundTripBindsTenantUserAndConnection() {
        McpCredentialCipher cipher = new McpCredentialCipher(config(7));
        String stored = cipher.encrypt("sensitive-personal-token",
                "tenant-1", "PERSONAL", "alice", "server-1");
        assertThat(stored).startsWith("enc:v1:active:");
        assertThat(stored).doesNotContain("sensitive-personal-token");
        assertThat(cipher.decrypt(stored, "tenant-1", "PERSONAL",
                "alice", "server-1")).isEqualTo("sensitive-personal-token");
        assertThatThrownBy(() -> cipher.decrypt(stored, "tenant-1",
                "PERSONAL", "bob", "server-1"))
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> cipher.decrypt(stored, "tenant-2",
                "PERSONAL", "alice", "server-1"))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void ciphertextCorruptionCannotBeUsed() {
        McpCredentialCipher cipher = new McpCredentialCipher(config(3));
        String stored = cipher.encrypt("token", "tenant", "SHARED", "tenant", "id");
        String changed = stored.substring(0, stored.length() - 1)
                + (stored.endsWith("A") ? "B" : "A");
        assertThatThrownBy(() -> cipher.decrypt(changed, "tenant",
                "SHARED", "tenant", "id"))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void rotationCanReadOldKeyButReencryptsWithActiveKey() {
        McpCredentialCipher old = new McpCredentialCipher(
                "old=" + Base64.getEncoder().encodeToString(new byte[32]));
        String encrypted = old.encrypt("rotated-token", "t", "PERSONAL", "u", "c");
        McpCredentialCipher rotated = new McpCredentialCipher(config(5)
                + ",old=" + Base64.getEncoder().encodeToString(new byte[32]));
        assertThat(rotated.needsRotation(encrypted)).isTrue();
        String clear = rotated.decrypt(encrypted, "t", "PERSONAL", "u", "c");
        String updated = rotated.encrypt(clear, "t", "PERSONAL", "u", "c");
        assertThat(updated).startsWith("enc:v1:active:");
        assertThat(rotated.needsRotation(updated)).isFalse();
    }

    @Test
    void missingKeyFailsClosedForAnyCredential() {
        McpCredentialCipher disabled = new McpCredentialCipher("");
        assertThatThrownBy(() -> disabled.encrypt(
                "secret", "t", "PERSONAL", "u", "c"))
                .isInstanceOf(IllegalStateException.class);
    }
}
