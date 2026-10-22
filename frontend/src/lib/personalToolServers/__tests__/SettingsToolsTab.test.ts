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
import { describe, it, expect, vi, afterEach } from 'vitest';
import { render, screen, fireEvent, cleanup } from '@testing-library/svelte';
import type { PersonalToolServerResponse } from '../types.ts';

if (typeof Element.prototype.animate === 'undefined') {
	Element.prototype.animate = vi.fn().mockReturnValue({
		onfinish: null,
		cancel: vi.fn(),
		finished: Promise.resolve()
	});
}

function makeServer(
	overrides: Partial<PersonalToolServerResponse> & { id: string; displayName: string }
): PersonalToolServerResponse {
	return {
		protocol: 'STRUCTURED',
		endpoint: 'https://example.com/mcp',
		authStrategy: 'NONE',
		authCredentialRedacted: null,
		authHeaderName: null,
		enabled: true,
		description: null,
		createdAt: '2026-01-01T00:00:00Z',
		updatedAt: '2026-01-01T00:00:00Z',
		...overrides
	};
}

let mockServers: PersonalToolServerResponse[] = [];
let mockIsLoading = false;
let mockError: string | null = null;

const mockLoadServers = vi.fn();
const mockCreateServer = vi.fn();
const mockUpdateServer = vi.fn();
const mockDeleteServer = vi.fn();
const mockVerifyServer = vi.fn();
const mockDiscoverTools = vi.fn();
const mockClearOnLogout = vi.fn();

vi.mock('#lib/personalToolServers/store.svelte.ts', () => ({
	personalToolServerStore: {
		get servers() { return mockServers; },
		get isLoading() { return mockIsLoading; },
		get error() { return mockError; },
		loadServers: mockLoadServers,
		createServer: mockCreateServer,
		updateServer: mockUpdateServer,
		deleteServer: mockDeleteServer,
		verifyServer: mockVerifyServer,
		discoverTools: mockDiscoverTools,
		clearOnLogout: mockClearOnLogout
	}
}));

vi.mock('svelte-sonner', () => ({
	toast: { success: vi.fn(), error: vi.fn() }
}));

vi.mock('#lib/stores/reducedMotion.svelte.ts', () => ({
	reducedMotionStore: { get active() { return true; } }
}));

const importComponent = () => import('../../components/SettingsToolsTab.svelte');

afterEach(() => {
	cleanup();
	mockServers = [];
	mockIsLoading = false;
	mockError = null;
	vi.clearAllMocks();
});

describe('SettingsToolsTab', () => {
	it('calls loadServers on mount', async () => {
		const Comp = (await importComponent()).default;
		render(Comp);
		expect(mockLoadServers).toHaveBeenCalled();
	});

	it('shows loading spinner when isLoading is true', async () => {
		mockIsLoading = true;
		const Comp = (await importComponent()).default;
		const { container } = render(Comp);
		expect(container.querySelector('.loading-state')).toBeTruthy();
	});

	it('shows error state', async () => {
		mockError = 'Failed to load personal tool servers.';
		const Comp = (await importComponent()).default;
		render(Comp);
		expect(screen.getByText('Failed to load personal tool servers.')).toBeTruthy();
	});

	it('shows empty state when no servers', async () => {
		const Comp = (await importComponent()).default;
		render(Comp);
		expect(screen.getByText('No personal tool servers')).toBeTruthy();
		expect(screen.getByText('Add your first server')).toBeTruthy();
	});

	it('renders server list', async () => {
		mockServers = [
			makeServer({ id: 's1', displayName: 'My MCP Server' }),
			makeServer({ id: 's2', displayName: 'Another Server', protocol: 'DECLARATIVE' })
		];
		const Comp = (await importComponent()).default;
		render(Comp);
		expect(screen.getByText('My MCP Server')).toBeTruthy();
		expect(screen.getByText('Another Server')).toBeTruthy();
	});

	it('shows server count with limit', async () => {
		mockServers = [makeServer({ id: 's1', displayName: 'Test' })];
		const Comp = (await importComponent()).default;
		render(Comp);
		expect(screen.getByText('1 / 10 server')).toBeTruthy();
	});

	it('shows protocol badge', async () => {
		mockServers = [makeServer({ id: 's1', displayName: 'MCP', protocol: 'STRUCTURED' })];
		const Comp = (await importComponent()).default;
		const { container } = render(Comp);
		const badge = container.querySelector('.server-protocol');
		expect(badge?.textContent).toBe('STRUCTURED');
	});

	it('shows disabled badge when server is disabled', async () => {
		mockServers = [makeServer({ id: 's1', displayName: 'Off Server', enabled: false })];
		const Comp = (await importComponent()).default;
		const { container } = render(Comp);
		const badge = container.querySelector('.server-disabled-badge');
		expect(badge).toBeTruthy();
		expect(badge?.textContent).toBe('Disabled');
	});

	it('shows endpoint in mono font', async () => {
		mockServers = [makeServer({ id: 's1', displayName: 'Test', endpoint: 'https://my-tools.dev/mcp' })];
		const Comp = (await importComponent()).default;
		render(Comp);
		expect(screen.getByText('https://my-tools.dev/mcp')).toBeTruthy();
	});

	it('shows description when present', async () => {
		mockServers = [makeServer({ id: 's1', displayName: 'Test', description: 'My dev tools' })];
		const Comp = (await importComponent()).default;
		render(Comp);
		expect(screen.getByText('My dev tools')).toBeTruthy();
	});

	it('shows auth strategy info', async () => {
		mockServers = [makeServer({ id: 's1', displayName: 'Test', authStrategy: 'BEARER_TOKEN', authCredentialRedacted: '***abcd' })];
		const Comp = (await importComponent()).default;
		render(Comp);
		expect(screen.getByText('Auth: Bearer token (***abcd)')).toBeTruthy();
	});

	it('renders action buttons for each server', async () => {
		mockServers = [makeServer({ id: 's1', displayName: 'Test' })];
		const Comp = (await importComponent()).default;
		render(Comp);
		expect(screen.getByLabelText('Edit Test')).toBeTruthy();
		expect(screen.getByLabelText('Verify Test')).toBeTruthy();
		expect(screen.getByLabelText('Discover tools from Test')).toBeTruthy();
		expect(screen.getByLabelText('Delete Test')).toBeTruthy();
	});

	it('opens add form when clicking Add server', async () => {
		const Comp = (await importComponent()).default;
		render(Comp);
		await fireEvent.click(screen.getByText('Add your first server'));
		expect(screen.getByText('Add tool server')).toBeTruthy();
		expect(screen.getByLabelText('Display name *')).toBeTruthy();
		expect(screen.getByLabelText('Protocol *')).toBeTruthy();
		expect(screen.getByLabelText('Endpoint *')).toBeTruthy();
	});

	it('opens edit form when clicking edit', async () => {
		mockServers = [makeServer({ id: 's1', displayName: 'My Server', endpoint: 'https://test.com' })];
		const Comp = (await importComponent()).default;
		render(Comp);
		await fireEvent.click(screen.getByLabelText('Edit My Server'));
		expect(screen.getByText('Edit tool server')).toBeTruthy();
	});

	it('shows delete confirmation dialog', async () => {
		mockServers = [makeServer({ id: 's1', displayName: 'Deletable' })];
		const Comp = (await importComponent()).default;
		render(Comp);
		await fireEvent.click(screen.getByLabelText('Delete Deletable'));
		expect(screen.getByText('Remove tool server')).toBeTruthy();
	});

	it('shows intro text', async () => {
		const Comp = (await importComponent()).default;
		render(Comp);
		expect(screen.getByText(/Connect your own tool servers/)).toBeTruthy();
	});

	it('shows protocol immutability hint in edit mode', async () => {
		mockServers = [makeServer({ id: 's1', displayName: 'Test' })];
		const Comp = (await importComponent()).default;
		render(Comp);
		await fireEvent.click(screen.getByLabelText('Edit Test'));
		expect(screen.getByText('Protocol cannot be changed after creation')).toBeTruthy();
	});

	it('shows conditional auth fields for bearer token', async () => {
		const Comp = (await importComponent()).default;
		render(Comp);
		await fireEvent.click(screen.getByText('Add your first server'));
		const authSelect = screen.getByLabelText('Authentication') as HTMLSelectElement;
		await fireEvent.change(authSelect, { target: { value: 'BEARER_TOKEN' } });
		expect(screen.getByLabelText('Credential')).toBeTruthy();
	});

	it('shows header name field for custom header auth', async () => {
		const Comp = (await importComponent()).default;
		render(Comp);
		await fireEvent.click(screen.getByText('Add your first server'));
		const authSelect = screen.getByLabelText('Authentication') as HTMLSelectElement;
		await fireEvent.change(authSelect, { target: { value: 'CUSTOM_HEADER' } });
		expect(screen.getByLabelText('Header name')).toBeTruthy();
	});

	it('has enable/disable toggle per server', async () => {
		mockServers = [makeServer({ id: 's1', displayName: 'Test', enabled: true })];
		const Comp = (await importComponent()).default;
		const { container } = render(Comp);
		const toggle = container.querySelector('.toggle-label input[type="checkbox"]') as HTMLInputElement;
		expect(toggle).toBeTruthy();
		expect(toggle.checked).toBe(true);
	});
});
