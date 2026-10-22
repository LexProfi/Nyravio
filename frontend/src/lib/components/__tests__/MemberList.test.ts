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
import MemberList from '../MemberList.svelte';

vi.mock('#lib/auth/service.svelte.ts', () => ({
	authService: {
		get user() {
			return { id: 'user-1', displayName: 'Test', role: 'SYSTEM_ADMIN' };
		}
	}
}));

afterEach(() => {
	cleanup();
});

const members = [
	{
		id: 'm1',
		projectId: 'p1',
		userId: 'user-1',
		roleLabel: 'Owner',
		joinedAt: '2026-01-01T00:00:00Z'
	},
	{
		id: 'm2',
		projectId: 'p1',
		userId: 'user-2',
		roleLabel: 'Member',
		joinedAt: '2026-01-02T00:00:00Z'
	}
];

describe('MemberList', () => {
	it('shows loading spinner when isLoading is true', () => {
		const { container } = render(MemberList, { members: [], ownerId: 'user-1', isLoading: true });
		expect(container.querySelector('[role="status"]')).toBeTruthy();
	});

	it('shows empty state when members array is empty', () => {
		render(MemberList, { members: [], ownerId: 'user-1' });
		expect(screen.getByText('No members yet')).toBeTruthy();
	});

	it('renders member list with role="list"', () => {
		const { container } = render(MemberList, { members, ownerId: 'user-1' });
		expect(container.querySelector('[role="list"]')).toBeTruthy();
	});

	it('renders member rows with user IDs', () => {
		render(MemberList, { members, ownerId: 'user-1' });
		expect(screen.getByText(/user-1/)).toBeTruthy();
		expect(screen.getByText(/user-2/)).toBeTruthy();
	});

	it('shows "Owner" indicator for owner', () => {
		const { container } = render(MemberList, { members, ownerId: 'user-1' });
		expect(container.querySelector('.owner-indicator')).toBeTruthy();
	});

	it('shows "(you)" badge for current user', () => {
		render(MemberList, { members, ownerId: 'user-1' });
		expect(screen.getByText('(you)')).toBeTruthy();
	});

	it('shows "Add member" button when onadd is provided and user is owner', () => {
		const onadd = vi.fn();
		render(MemberList, { members, ownerId: 'user-1', onadd });
		expect(screen.getByText('Add member')).toBeTruthy();
	});

	it('does not show "Add member" when onadd is undefined', () => {
		render(MemberList, { members, ownerId: 'user-1' });
		expect(screen.queryByText('Add member')).toBeNull();
	});

	it('calls onadd when "Add member" clicked', async () => {
		const onadd = vi.fn();
		render(MemberList, { members, ownerId: 'user-1', onadd });
		await fireEvent.click(screen.getByText('Add member'));
		expect(onadd).toHaveBeenCalledOnce();
	});

	it('shows remove button for non-owner members when onremove provided and user is owner', () => {
		const onremove = vi.fn();
		render(MemberList, { members, ownerId: 'user-1', onremove });
		expect(screen.getByLabelText('Remove member user-2')).toBeTruthy();
	});
});
