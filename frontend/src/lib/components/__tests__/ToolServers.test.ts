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

// @vitest-environment jsdom
import { describe, it, expect, vi, beforeEach, afterEach } from 'vitest';
import { render, screen, fireEvent, cleanup, waitFor } from '@testing-library/svelte';
import type { ToolServerResponse } from '#lib/admin/types.ts';

if (typeof Element.prototype.animate === 'undefined') {
	Element.prototype.animate = vi.fn().mockReturnValue({
		onfinish: null,
		cancel: vi.fn(),
		finished: Promise.resolve()
	});
}

vi.mock('#lib/admin/api.ts', () => ({
	adminApi: {
		listToolServers: vi.fn(),
		getToolServer: vi.fn(),
		createToolServer: vi.fn(),
		updateToolServer: vi.fn(),
		deleteToolServer: vi.fn(),
		verifyToolServer: vi.fn(),
		discoverToolServerTools: vi.fn(),
		getToolServerHealth: vi.fn(),
		checkToolServerHealth: vi.fn()
	}
}));

vi.mock('svelte-sonner', () => ({
	toast: { success: vi.fn(), error: vi.fn() }
}));

import { adminApi } from '#lib/admin/api.ts';
import ToolServers from '../admin/ToolServers.svelte';

function renderServers() {
	return render(ToolServers, {
		catalogs: {
			valid: () => true,
			groups: { items: [], ensure: vi.fn() }
		} as unknown as import('#lib/admin/catalogs.ts').AdminCatalogs
	});
}
const mockServer: ToolServerResponse = {
	id: 'ts-1',
	displayName: 'Test MCP Server',
	protocol: 'STRUCTURED',
	endpoint: 'https://tools.example.com/mcp',
	authStrategy: 'BEARER_TOKEN',
	authCredentialRedacted: 'sk-***abc',
	authHeaderName: null,
	enabled: true,
	description: 'A test tool server',
	writeActionDefault: 'REQUIRE_CONFIRMATION',
	accessGroups: [],
	createdAt: '2026-01-01T00:00:00Z',
	updatedAt: '2026-01-01T00:00:00Z',
	lastModifiedBy: 'admin',
	healthStatus: 'HEALTHY',
	lastHealthCheck: '2026-01-01T00:00:00Z'
};

const mockServer2: ToolServerResponse = {
	...mockServer,
	id: 'ts-2',
	displayName: 'Degraded Server',
	healthStatus: 'DEGRADED',
	enabled: false
};

const mockServerUnreachable: ToolServerResponse = {
	...mockServer,
	id: 'ts-3',
	displayName: 'Unreachable Server',
	healthStatus: 'UNREACHABLE'
};

beforeEach(() => {
	vi.clearAllMocks();
});

afterEach(() => {
	cleanup();
});

describe('ToolServers', () => {
	it('renders loading state initially', () => {
		vi.mocked(adminApi.listToolServers).mockReturnValue(new Promise(() => {}));
		const { container } = renderServers();
		expect(container.querySelector('.loading-state')).toBeTruthy();
	});

	it('renders server list after load', async () => {
		vi.mocked(adminApi.listToolServers).mockResolvedValue([mockServer, mockServer2]);
		renderServers();
		await waitFor(() => {
			expect(screen.getByText('Test MCP Server')).toBeTruthy();
			expect(screen.getByText('Degraded Server')).toBeTruthy();
		});
		expect(screen.getByText('2 servers')).toBeTruthy();
	});

	it('renders empty state when no servers', async () => {
		vi.mocked(adminApi.listToolServers).mockResolvedValue([]);
		renderServers();
		await waitFor(() => {
			expect(screen.getByText('No tool servers configured.')).toBeTruthy();
		});
		expect(screen.getByText('0 servers')).toBeTruthy();
	});

	it('renders error state on load failure', async () => {
		vi.mocked(adminApi.listToolServers).mockRejectedValue(new Error('Network error'));
		renderServers();
		await waitFor(() => {
			expect(screen.getByText('Network error')).toBeTruthy();
		});
		expect(screen.getByText('Retry')).toBeTruthy();
	});

	it('shows health status dots', async () => {
		vi.mocked(adminApi.listToolServers).mockResolvedValue([
			mockServer,
			mockServer2,
			mockServerUnreachable
		]);
		const { container } = renderServers();
		await waitFor(() => {
			expect(screen.getByText('Test MCP Server')).toBeTruthy();
		});
		const dots = container.querySelectorAll('.health-dot');
		expect(dots.length).toBe(3);
	});

	it('shows protocol badge', async () => {
		vi.mocked(adminApi.listToolServers).mockResolvedValue([mockServer]);
		renderServers();
		await waitFor(() => {
			expect(screen.getByText('STRUCTURED')).toBeTruthy();
		});
	});

	it('shows the origin without private endpoint paths in metadata', async () => {
		vi.mocked(adminApi.listToolServers).mockResolvedValue([mockServer]);
		renderServers();
		await waitFor(() => {
			expect(screen.getByText('https://tools.example.com')).toBeTruthy();
		});
	});

	it('opens add form on button click', async () => {
		vi.mocked(adminApi.listToolServers).mockResolvedValue([]);
		renderServers();
		await waitFor(() => {
			expect(screen.getByText('Add server')).toBeTruthy();
		});
		await fireEvent.click(screen.getByText('Add server'));
		expect(screen.getByText('Add tool server')).toBeTruthy();
		expect(screen.getByLabelText('Display name *')).toBeTruthy();
		expect(screen.getByLabelText('Endpoint *')).toBeTruthy();
		expect(screen.getByLabelText('Protocol *')).toBeTruthy();
		expect(screen.getByLabelText('Auth strategy')).toBeTruthy();
	});

	it('opens edit form with populated fields', async () => {
		vi.mocked(adminApi.listToolServers).mockResolvedValue([mockServer]);
		renderServers();
		await waitFor(() => {
			expect(screen.getByText('Test MCP Server')).toBeTruthy();
		});
		await fireEvent.click(screen.getByText('Edit'));
		expect(screen.getByText('Edit tool server')).toBeTruthy();
		const nameInput = screen.getByLabelText('Display name *') as HTMLInputElement;
		expect(nameInput.value).toBe('Test MCP Server');
		const endpointInput = screen.getByLabelText('Endpoint *') as HTMLInputElement;
		expect(endpointInput.value).toBe('https://tools.example.com/mcp');
	});

	it('shows conditional auth fields for BEARER_TOKEN', async () => {
		vi.mocked(adminApi.listToolServers).mockResolvedValue([mockServer]);
		renderServers();
		await waitFor(() => {
			expect(screen.getByText('Test MCP Server')).toBeTruthy();
		});
		await fireEvent.click(screen.getByText('Edit'));
		expect(screen.getByLabelText('Credential')).toBeTruthy();
		expect(screen.queryByLabelText('Header name')).toBeNull();
	});

	it('shows header name field for CUSTOM_HEADER', async () => {
		const customHeaderServer = {
			...mockServer,
			id: 'ts-ch',
			authStrategy: 'CUSTOM_HEADER' as const,
			authHeaderName: 'X-API-Key'
		};
		vi.mocked(adminApi.listToolServers).mockResolvedValue([customHeaderServer]);
		renderServers();
		await waitFor(() => {
			expect(screen.getByText('Test MCP Server')).toBeTruthy();
		});
		await fireEvent.click(screen.getByText('Edit'));
		expect(screen.getByLabelText('Credential')).toBeTruthy();
		expect(screen.getByLabelText('Header name')).toBeTruthy();
	});

	it('hides credential fields when auth is NONE', async () => {
		vi.mocked(adminApi.listToolServers).mockResolvedValue([]);
		renderServers();
		await waitFor(() => {
			expect(screen.getByText('Add server')).toBeTruthy();
		});
		await fireEvent.click(screen.getByText('Add server'));
		expect(screen.queryByLabelText('Credential')).toBeNull();
	});

	it('handles delete confirmation', async () => {
		vi.mocked(adminApi.listToolServers).mockResolvedValue([mockServer]);
		vi.mocked(adminApi.deleteToolServer).mockResolvedValue(undefined);
		renderServers();
		await waitFor(() => {
			expect(screen.getByText('Test MCP Server')).toBeTruthy();
		});
		await fireEvent.click(screen.getByText('Delete'));
		expect(screen.getByText('Delete tool server')).toBeTruthy();
	});

	it('shows enabled/disabled toggle', async () => {
		vi.mocked(adminApi.listToolServers).mockResolvedValue([mockServer, mockServer2]);
		renderServers();
		await waitFor(() => {
			expect(screen.getByText('Test MCP Server')).toBeTruthy();
		});
		expect(screen.getByText('Enabled')).toBeTruthy();
		expect(screen.getByText('Disabled')).toBeTruthy();
	});

	it('calls createToolServer on form submit', async () => {
		vi.mocked(adminApi.listToolServers).mockResolvedValue([]);
		const created = { ...mockServer, id: 'ts-new', displayName: 'New Server' };
		vi.mocked(adminApi.createToolServer).mockResolvedValue(created);
		renderServers();
		await waitFor(() => {
			expect(screen.getByText('Add server')).toBeTruthy();
		});
		await fireEvent.click(screen.getByText('Add server'));

		const nameInput = screen.getByLabelText('Display name *') as HTMLInputElement;
		const endpointInput = screen.getByLabelText('Endpoint *') as HTMLInputElement;
		await fireEvent.input(nameInput, { target: { value: 'New Server' } });
		await fireEvent.input(endpointInput, { target: { value: 'https://new.example.com' } });
		await fireEvent.click(screen.getByText('Create'));

		await waitFor(() => {
			expect(adminApi.createToolServer).toHaveBeenCalledOnce();
		});
	});

	it('shows verify result inline', async () => {
		vi.mocked(adminApi.listToolServers).mockResolvedValue([mockServer]);
		vi.mocked(adminApi.verifyToolServer).mockResolvedValue({
			success: true,
			serverName: 'TestMCP',
			serverVersion: '1.0.0',
			toolCount: 3,
			tools: [
				{ name: 'search', description: 'Search the web' },
				{ name: 'calculate', description: null }
			],
			errorMessage: null,
			responseTimeMs: 42
		});
		renderServers();
		await waitFor(() => {
			expect(screen.getByText('Test MCP Server')).toBeTruthy();
		});
		await fireEvent.click(screen.getByText('Verify'));
		await waitFor(() => {
			expect(screen.getByText('Connection verified')).toBeTruthy();
			expect(screen.getByText('42ms')).toBeTruthy();
			expect(screen.getByText('Tools: 3')).toBeTruthy();
		});
	});

	it('shows verify failure inline', async () => {
		vi.mocked(adminApi.listToolServers).mockResolvedValue([mockServer]);
		vi.mocked(adminApi.verifyToolServer).mockRejectedValue(new Error('Connection refused'));
		renderServers();
		await waitFor(() => {
			expect(screen.getByText('Test MCP Server')).toBeTruthy();
		});
		await fireEvent.click(screen.getByText('Verify'));
		await waitFor(() => {
			expect(screen.getByText('Verification failed')).toBeTruthy();
			expect(screen.getByText('Connection refused')).toBeTruthy();
		});
	});

	it('shows discovery result inline', async () => {
		vi.mocked(adminApi.listToolServers).mockResolvedValue([mockServer]);
		vi.mocked(adminApi.discoverToolServerTools).mockResolvedValue({
			serverId: 'ts-1',
			serverName: 'TestMCP',
			tools: [
				{ name: 'web_search', description: 'Search the web', inputSchema: '{"type":"object"}' },
				{ name: 'calculate', description: null, inputSchema: null }
			]
		});
		renderServers();
		await waitFor(() => {
			expect(screen.getByText('Test MCP Server')).toBeTruthy();
		});
		await fireEvent.click(screen.getByText('Discover'));
		await waitFor(() => {
			expect(screen.getByText('Discovered 2 tools')).toBeTruthy();
			expect(screen.getByText('web_search')).toBeTruthy();
			expect(screen.getByText('calculate')).toBeTruthy();
		});
	});
});

it('requires replacement before saving a credentialed server at a different endpoint', async () => {
	vi.mocked(adminApi.listToolServers).mockResolvedValue([mockServer]);
	renderServers();
	await fireEvent.click(await screen.findByText('Edit'));
	await fireEvent.input(screen.getByLabelText('Endpoint *'), {
		target: { value: 'https://other.example.org/mcp' }
	});
	expect(screen.getByText('Enter a new credential for the changed destination.')).toBeTruthy();
	expect((screen.getByText('Save changes').closest('button') as HTMLButtonElement).disabled).toBe(
		true
	);
});
