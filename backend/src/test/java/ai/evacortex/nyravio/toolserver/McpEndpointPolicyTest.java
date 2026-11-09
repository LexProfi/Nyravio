/* Nyravio — Open-Source AI Workspace. SPDX-License-Identifier: Apache-2.0 */
package ai.evacortex.nyravio.toolserver;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import java.net.InetAddress;
import org.junit.jupiter.api.Test;

class McpEndpointPolicyTest {
    @Test void blocksLoopbackUnlessOptedIn() {
        assertThatThrownBy(() -> McpEndpointPolicy.validate(
                "http://127.0.0.1:8080/mcp", false))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(McpEndpointPolicy.validate("http://127.0.0.1:8080/mcp", true)
                .getHost()).isEqualTo("127.0.0.1");
    }

    @Test void blocksCredentialsAndInvalidSchemes() {
        assertThatThrownBy(() -> McpEndpointPolicy.validate(
                "http://admin:secret@localhost/mcp", true))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> McpEndpointPolicy.validate(
                "file:///etc/passwd", true))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test void blocksMetadataAndInternalIps() {
        assertThatThrownBy(() -> McpEndpointPolicy.validate(
                "http://169.254.169.254/latest", false))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> McpEndpointPolicy.validate(
                "http://[::1]/mcp", false))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test void privateAddressRangesAreDenied() throws Exception {
        assertThat(McpEndpointPolicy.isForbiddenAddress(
                InetAddress.getByName("100.64.0.1"))).isTrue();
        assertThat(McpEndpointPolicy.isForbiddenAddress(
                InetAddress.getByName("10.3.2.1"))).isTrue();
        assertThat(McpEndpointPolicy.isForbiddenAddress(
                InetAddress.getByName("8.8.8.8"))).isFalse();
    }
}
