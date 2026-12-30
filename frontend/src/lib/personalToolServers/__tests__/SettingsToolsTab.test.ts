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
		get servers() {
			return mockServers;
		},
		get isLoading() {
			return mockIsLoading;
		},
		get error() {
			return mockError;
		},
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
	reducedMotionStore: {
		get active() {
			return true;
		}
	}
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
		const { container } = render(Comp);
		expect(container.textContent).not.toContain('\\t');
		expect(screen.getByText('Allow conversation search')).toBeTruthy();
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
		mockServers = [
			makeServer({ id: 's1', displayName: 'Test', endpoint: 'https://my-tools.dev/mcp' })
		];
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
		mockServers = [
			makeServer({
				id: 's1',
				displayName: 'Test',
				authStrategy: 'BEARER_TOKEN',
				authCredentialRedacted: '***abcd'
			})
		];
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
		mockServers = [
			makeServer({ id: 's1', displayName: 'My Server', endpoint: 'https://test.com' })
		];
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
		const toggle = container.querySelector(
			'.toggle-label input[type="checkbox"]'
		) as HTMLInputElement;
		expect(toggle).toBeTruthy();
		expect(toggle.checked).toBe(true);
	});

	it('calls createServer on add form submit', async () => {
		mockCreateServer.mockResolvedValue(makeServer({ id: 's-new', displayName: 'New' }));
		const Comp = (await importComponent()).default;
		render(Comp);
		await fireEvent.click(screen.getByText('Add your first server'));
		const nameInput = screen.getByLabelText('Display name *') as HTMLInputElement;
		const endpointInput = screen.getByLabelText('Endpoint *') as HTMLInputElement;
		await fireEvent.input(nameInput, { target: { value: 'New Server' } });
		await fireEvent.input(endpointInput, { target: { value: 'https://new.example.com' } });
		const form = nameInput.closest('form')!;
		await fireEvent.submit(form);
		expect(mockCreateServer).toHaveBeenCalled();
	});

	it('calls updateServer on edit form submit', async () => {
		mockServers = [makeServer({ id: 's1', displayName: 'Old Name', endpoint: 'https://old.com' })];
		mockUpdateServer.mockResolvedValue(makeServer({ id: 's1', displayName: 'New Name' }));
		const Comp = (await importComponent()).default;
		render(Comp);
		await fireEvent.click(screen.getByLabelText('Edit Old Name'));
		const nameInput = screen.getByLabelText('Display name *') as HTMLInputElement;
		await fireEvent.input(nameInput, { target: { value: 'New Name' } });
		const form = nameInput.closest('form')!;
		await fireEvent.submit(form);
		expect(mockUpdateServer).toHaveBeenCalledWith(
			's1',
			expect.objectContaining({ displayName: 'New Name' })
		);
	});

	it('calls deleteServer on confirm', async () => {
		mockServers = [makeServer({ id: 's1', displayName: 'Bye' })];
		mockDeleteServer.mockResolvedValue(undefined);
		const Comp = (await importComponent()).default;
		render(Comp);
		await fireEvent.click(screen.getByLabelText('Delete Bye'));
		const confirmBtn = screen.getByText('Remove');
		await fireEvent.click(confirmBtn);
		expect(mockDeleteServer).toHaveBeenCalledWith('s1');
	});

	it('calls updateServer on toggle', async () => {
		mockServers = [makeServer({ id: 's1', displayName: 'Toggler', enabled: true })];
		mockUpdateServer.mockResolvedValue(
			makeServer({ id: 's1', displayName: 'Toggler', enabled: false })
		);
		const Comp = (await importComponent()).default;
		const { container } = render(Comp);
		const toggle = container.querySelector(
			'.toggle-label input[type="checkbox"]'
		) as HTMLInputElement;
		await fireEvent.change(toggle);
		expect(mockUpdateServer).toHaveBeenCalledWith(
			's1',
			expect.objectContaining({ enabled: false })
		);
	});

	it('preserves authHeaderName on toggle for CUSTOM_HEADER', async () => {
		mockServers = [
			makeServer({
				id: 's1',
				displayName: 'CH',
				enabled: true,
				authStrategy: 'CUSTOM_HEADER',
				authHeaderName: 'X-Key'
			})
		];
		mockUpdateServer.mockResolvedValue(makeServer({ id: 's1', displayName: 'CH', enabled: false }));
		const Comp = (await importComponent()).default;
		const { container } = render(Comp);
		const toggle = container.querySelector(
			'.toggle-label input[type="checkbox"]'
		) as HTMLInputElement;
		await fireEvent.change(toggle);
		expect(mockUpdateServer).toHaveBeenCalledWith(
			's1',
			expect.objectContaining({ authHeaderName: 'X-Key' })
		);
	});

	it('shows verify success panel', async () => {
		mockServers = [makeServer({ id: 's1', displayName: 'Verified' })];
		mockVerifyServer.mockResolvedValue({
			success: true,
			serverName: 'TestMCP',
			serverVersion: '2.0',
			toolCount: 2,
			tools: [{ name: 'tool_a', description: 'Tool A' }],
			errorMessage: null,
			responseTimeMs: 55
		});
		const Comp = (await importComponent()).default;
		render(Comp);
		await fireEvent.click(screen.getByLabelText('Verify Verified'));
		expect(screen.getByText('Connection verified')).toBeTruthy();
		expect(screen.getByText('55ms')).toBeTruthy();
	});

	it('shows verify failure panel', async () => {
		mockServers = [makeServer({ id: 's1', displayName: 'Fail' })];
		mockVerifyServer.mockRejectedValue(new Error('Connection refused'));
		const Comp = (await importComponent()).default;
		render(Comp);
		await fireEvent.click(screen.getByLabelText('Verify Fail'));
		expect(screen.getByText('Verification failed')).toBeTruthy();
		expect(screen.getByText('Connection refused')).toBeTruthy();
	});

	it('shows discover results panel', async () => {
		mockServers = [makeServer({ id: 's1', displayName: 'Disco' })];
		mockDiscoverTools.mockResolvedValue({
			serverId: 's1',
			serverName: 'Disco',
			tools: [{ name: 'my_tool', description: 'Does stuff', inputSchema: '{"type":"object"}' }]
		});
		const Comp = (await importComponent()).default;
		render(Comp);
		await fireEvent.click(screen.getByLabelText('Discover tools from Disco'));
		expect(screen.getByText('Discovered 1 tool')).toBeTruthy();
		expect(screen.getByText('my_tool')).toBeTruthy();
	});

	it('shows discover error panel instead of toast', async () => {
		mockServers = [makeServer({ id: 's1', displayName: 'ErrDisco' })];
		mockDiscoverTools.mockRejectedValue(new Error('Timeout'));
		const Comp = (await importComponent()).default;
		render(Comp);
		await fireEvent.click(screen.getByLabelText('Discover tools from ErrDisco'));
		expect(screen.getByText('Discovery failed')).toBeTruthy();
		expect(screen.getByText('Timeout')).toBeTruthy();
	});

	it('disables save button when form is empty', async () => {
		const Comp = (await importComponent()).default;
		const { container } = render(Comp);
		await fireEvent.click(screen.getByText('Add your first server'));
		const submitBtn = container.querySelector(
			'.form-actions button[type="submit"]'
		) as HTMLButtonElement;
		expect(submitBtn).toBeTruthy();
		expect(submitBtn.disabled).toBe(true);
	});

	it('shows limit count at max servers', async () => {
		mockServers = Array.from({ length: 10 }, (_, i) =>
			makeServer({ id: `s${i}`, displayName: `Server ${i}` })
		);
		const Comp = (await importComponent()).default;
		render(Comp);
		expect(screen.getByText('10 / 10 servers')).toBeTruthy();
	});

	it('cancel button closes form', async () => {
		const Comp = (await importComponent()).default;
		render(Comp);
		await fireEvent.click(screen.getByText('Add your first server'));
		expect(screen.getByText('Add tool server')).toBeTruthy();
		await fireEvent.click(screen.getByText('Cancel'));
		expect(screen.queryByText('Add tool server')).toBeNull();
	});

	it('disables toggle checkbox during toggle', async () => {
		let resolveUpdate: (v: PersonalToolServerResponse) => void;
		mockUpdateServer.mockImplementation(
			() =>
				new Promise((r) => {
					resolveUpdate = r;
				})
		);
		mockServers = [makeServer({ id: 's1', displayName: 'Tog', enabled: true })];
		const Comp = (await importComponent()).default;
		const { container } = render(Comp);
		const toggle = container.querySelector(
			'.toggle-label input[type="checkbox"]'
		) as HTMLInputElement;
		await fireEvent.change(toggle);
		expect(toggle.disabled).toBe(true);
		resolveUpdate!(makeServer({ id: 's1', displayName: 'Tog', enabled: false }));
	});

	it('dismisses verify panel', async () => {
		mockServers = [makeServer({ id: 's1', displayName: 'V' })];
		mockVerifyServer.mockResolvedValue({
			success: true,
			serverName: 'V',
			serverVersion: '1.0',
			toolCount: 0,
			tools: [],
			errorMessage: null,
			responseTimeMs: 10
		});
		const Comp = (await importComponent()).default;
		render(Comp);
		await fireEvent.click(screen.getByLabelText('Verify V'));
		expect(screen.getByText('Connection verified')).toBeTruthy();
		await fireEvent.click(screen.getByText('Dismiss'));
		expect(screen.queryByText('Connection verified')).toBeNull();
	});

	it('dismisses discover error panel', async () => {
		mockServers = [makeServer({ id: 's1', displayName: 'DE' })];
		mockDiscoverTools.mockRejectedValue(new Error('Fail'));
		const Comp = (await importComponent()).default;
		render(Comp);
		await fireEvent.click(screen.getByLabelText('Discover tools from DE'));
		expect(screen.getByText('Discovery failed')).toBeTruthy();
		await fireEvent.click(screen.getByText('Dismiss'));
		expect(screen.queryByText('Discovery failed')).toBeNull();
	});

	it('closes form on Escape key', async () => {
		const Comp = (await importComponent()).default;
		const { container } = render(Comp);
		await fireEvent.click(screen.getByText('Add your first server'));
		expect(screen.getByText('Add tool server')).toBeTruthy();
		const overlay = container.querySelector('.form-overlay')!;
		await fireEvent.keyDown(overlay, { key: 'Escape' });
		expect(screen.queryByText('Add tool server')).toBeNull();
	});

	it('closes form on backdrop click', async () => {
		const Comp = (await importComponent()).default;
		const { container } = render(Comp);
		await fireEvent.click(screen.getByText('Add your first server'));
		expect(screen.getByText('Add tool server')).toBeTruthy();
		const overlay = container.querySelector('.form-overlay')!;
		await fireEvent.click(overlay);
		expect(screen.queryByText('Add tool server')).toBeNull();
	});

	it('form dialog has aria-modal and aria-labelledby', async () => {
		const Comp = (await importComponent()).default;
		const { container } = render(Comp);
		await fireEvent.click(screen.getByText('Add your first server'));
		const dialog = container.querySelector('[role="dialog"]') as HTMLElement;
		expect(dialog.getAttribute('aria-modal')).toBe('true');
		expect(dialog.getAttribute('aria-labelledby')).toBe('pts-dialog-title');
	});
});

describe('permission summary', () => {
	const name = 'personal::Lab::add';
	const other = 'personal::Lab::edit';
	const pref = { qualifiedToolName: name, trustLevel: 'ALWAYS' as const, updatedAt: '' };
	afterEach(() => vi.restoreAllMocks());
	it.each([
		{ temp: [name], saved: [], count: 1 },
		{ temp: [], saved: [pref], count: 1 },
		{ temp: [name], saved: [pref], count: 1 },
		{ temp: [name, other], saved: [pref], count: 2 },
		{ temp: [], saved: [{ ...pref, trustLevel: 'ASK' as const, sessionReset: true }], count: 0 }
	])('counts each tool with a permission once %#', async ({ temp, saved, count }) => {
		const api = await import('../approvalApi.ts');
		vi.spyOn(api, 'listTrustPreferences').mockResolvedValue(saved);
		vi.spyOn(api, 'trustPolicy').mockResolvedValue({ ceiling: 'ALWAYS', temporaryTools: temp });
		render((await importComponent()).default);
		expect(
			await screen.findByText(count + ' tool' + (count === 1 ? '' : 's') + ' with permissions')
		).toBeTruthy();
		if (!count) expect(screen.getByText(/reset to Ask/)).toBeTruthy();
	});
	it('refreshes at grant expiry and after individual and bulk revocation', async () => {
		const api = await import('../approvalApi.ts');
		vi.spyOn(api, 'listTrustPreferences').mockResolvedValue([]);
		const policy = vi
			.spyOn(api, 'trustPolicy')
			.mockResolvedValueOnce({
				ceiling: 'SESSION',
				temporaryTools: [name, other, 'expired'],
				refreshAfterMs: 100
			})
			.mockResolvedValueOnce({ ceiling: 'SESSION', temporaryTools: [name, other] })
			.mockResolvedValue({ ceiling: 'SESSION', temporaryTools: [other] });
		const revoke = vi.spyOn(api, 'revokeTrust').mockResolvedValue();
		const clear = vi.spyOn(api, 'revokeAllTrust').mockResolvedValue();
		render((await importComponent()).default);
		await screen.findByText('2 tools with permissions');
		expect(policy).toHaveBeenCalledTimes(2);
		await fireEvent.click(screen.getByText('Revoke all permissions for ' + name));
		await screen.findByText('1 tool with permissions');
		expect(revoke).toHaveBeenCalledWith(name);
		await fireEvent.click(screen.getByText('Clear all trust preferences'));
		expect(clear).toHaveBeenCalledOnce();
		expect(screen.queryByText('Trust preferences')).toBeNull();
	});
});
