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

export interface SettingsEntry {
	label: string;
	description: string;
	tab: string;
	section: string;
}

export interface SearchResult {
	entry: SettingsEntry;
	highlights: {
		label: HighlightSpan[];
		description: HighlightSpan[];
		section: HighlightSpan[];
	};
}

export interface HighlightSpan {
	text: string;
	match: boolean;
}

export interface GroupedResults {
	tab: string;
	tabLabel: string;
	results: SearchResult[];
}

const TAB_LABELS: Record<string, string> = {
	profile: 'Profile',
	chat: 'Chat',
	display: 'Display',
	accessibility: 'Accessibility',
	account: 'Account',
	shortcuts: 'Shortcuts',
	notifications: 'Notifications',
	tools: 'Tools',
	'api-keys': 'API Keys',
	admin: 'Admin'
};

const SETTINGS_ENTRIES: SettingsEntry[] = [
	// Profile tab
	{
		label: 'Display name',
		description: 'Your personal display name visible to other users',
		tab: 'profile',
		section: 'Profile'
	},
	{
		label: 'Email',
		description: 'Your email address associated with the account',
		tab: 'profile',
		section: 'Profile'
	},
	{
		label: 'Role',
		description: 'Your account role and permissions',
		tab: 'profile',
		section: 'Profile'
	},
	{
		label: 'MFA',
		description: 'Multi-factor authentication status',
		tab: 'profile',
		section: 'Profile'
	},
	{
		label: 'Account created',
		description: 'Date your account was created',
		tab: 'profile',
		section: 'Profile'
	},

	// Chat tab
	{
		label: 'Auto-routing',
		description: 'Let the system pick the best model for each request',
		tab: 'chat',
		section: 'Model selection'
	},
	{
		label: 'Personal default model',
		description: 'Default model for new conversations when auto-routing is off',
		tab: 'chat',
		section: 'Model selection'
	},
	{
		label: 'Custom instructions',
		description: 'Tell the AI about your preferences, role, or how it should respond',
		tab: 'chat',
		section: 'Custom instructions'
	},
	{
		label: 'Verbosity',
		description: 'How detailed should responses be — concise, balanced, or detailed',
		tab: 'chat',
		section: 'Verbosity'
	},
	{
		label: 'Formality',
		description: 'What tone should the AI use — casual, neutral, or formal',
		tab: 'chat',
		section: 'Formality'
	},
	{
		label: 'Code style',
		description: 'How code responses are formatted — minimal, standard, or verbose comments',
		tab: 'chat',
		section: 'Code style'
	},
	{
		label: 'Response language',
		description: 'Preferred language for AI responses (IETF tag)',
		tab: 'chat',
		section: 'Response language'
	},
	{
		label: 'Send behavior',
		description: 'How pressing Enter works in the message composer',
		tab: 'chat',
		section: 'Send behavior'
	},
	{
		label: 'Message font size',
		description: 'Text size in chat messages — small, medium, or large',
		tab: 'chat',
		section: 'Message font size'
	},
	{
		label: 'Code block theme',
		description: 'Syntax highlighting theme for code blocks',
		tab: 'chat',
		section: 'Code block theme'
	},
	{
		label: 'Thinking block display',
		description:
			'Default behavior for AI reasoning blocks — auto-collapse, always expanded, or collapsed',
		tab: 'chat',
		section: 'Thinking block display'
	},
	{
		label: 'Auto-title conversations',
		description: 'Automatically generate a title based on the first message',
		tab: 'chat',
		section: 'Chat behavior'
	},
	{
		label: 'Auto-scroll to new messages',
		description: 'Automatically scroll down as new content streams in',
		tab: 'chat',
		section: 'Chat behavior'
	},
	{
		label: 'Notification sound',
		description: 'Play a sound when a response finishes generating',
		tab: 'chat',
		section: 'Chat behavior'
	},

	// Display tab
	{
		label: 'Theme',
		description: 'Visual appearance — light, dark, or follow system setting',
		tab: 'display',
		section: 'Theme'
	},
	{
		label: 'Timestamp format',
		description: 'How timestamps are displayed — relative or absolute',
		tab: 'display',
		section: 'Timestamp format'
	},
	{
		label: 'Sidebar default',
		description: 'Initial sidebar state on desktop — expanded or collapsed',
		tab: 'display',
		section: 'Sidebar default'
	},
	{
		label: 'Restart onboarding',
		description: 'Restart the initial setup wizard to review key settings',
		tab: 'display',
		section: 'Setup'
	},

	// Accessibility tab
	{
		label: 'Reduced motion',
		description: 'Control whether animations and transitions are shown',
		tab: 'accessibility',
		section: 'Reduced motion'
	},
	{
		label: 'Interface font size',
		description:
			'Adjust text size across the entire interface — small, medium, large, or extra large',
		tab: 'accessibility',
		section: 'Font size'
	},

	// Account tab
	{
		label: 'Change password',
		description: 'Update your account password',
		tab: 'account',
		section: 'Change password'
	},
	{
		label: 'Two-factor authentication',
		description: 'Enable or disable two-factor authentication (MFA)',
		tab: 'account',
		section: 'Two-factor authentication'
	},
	{
		label: 'Active sessions',
		description: 'Manage your active sessions across devices',
		tab: 'account',
		section: 'Active sessions'
	},
	{
		label: 'Export data',
		description: 'Download a copy of your account data',
		tab: 'account',
		section: 'Export your data'
	},
	{
		label: 'Delete account',
		description: 'Permanently delete your account with grace period',
		tab: 'account',
		section: 'Delete account'
	},

	// Shortcuts tab
	{
		label: 'Keyboard shortcuts',
		description: 'Reference for all available keyboard shortcuts',
		tab: 'shortcuts',
		section: 'Keyboard shortcuts'
	},

	// Notifications tab
	{
		label: 'Shared conversations',
		description: 'Notify when someone shares a conversation with you or adds you as a collaborator',
		tab: 'notifications',
		section: 'Notification categories'
	},
	{
		label: 'System announcements',
		description: 'Important updates about service changes, maintenance, and new features',
		tab: 'notifications',
		section: 'Notification categories'
	},
	{
		label: 'Quota warnings',
		description: 'Alerts when you are approaching or have exceeded your usage quota',
		tab: 'notifications',
		section: 'Notification categories'
	},

	// Tools tab
	{
		label: 'Tool servers',
		description: 'Connect your own tool servers to extend the AI with custom integrations',
		tab: 'tools',
		section: 'Tool servers'
	},
	{
		label: 'Trust preferences',
		description: 'Configure tool trust levels — ask every time, per conversation, or always allow',
		tab: 'tools',
		section: 'Trust preferences'
	},

	// Admin tab
	{
		label: 'Model management',
		description: 'Register, configure, and manage available AI models',
		tab: 'admin',
		section: 'Model management'
	},
	{
		label: 'Provider management',
		description: 'Configure AI provider connections and credentials',
		tab: 'admin',
		section: 'Provider management'
	},
	{
		label: 'Federation providers',
		description: 'Configure SSO and federated identity providers',
		tab: 'admin',
		section: 'Federation providers'
	},
	{
		label: 'User management',
		description: 'Manage user accounts, roles, and permissions',
		tab: 'admin',
		section: 'User management'
	},
	{
		label: 'Group management',
		description: 'Create and manage user groups, assign members',
		tab: 'admin',
		section: 'Group management'
	},
	{
		label: 'Permission management',
		description: 'Grant and revoke permissions for users and groups',
		tab: 'admin',
		section: 'Permission management'
	},
	{
		label: 'Tool servers (admin)',
		description: 'Manage system-wide tool server configurations',
		tab: 'admin',
		section: 'Tool servers'
	},
	{
		label: 'Context engine telemetry',
		description: 'Monitor context engine and retrieval performance',
		tab: 'admin',
		section: 'Context engine telemetry'
	},
	{
		label: 'Background tasks',
		description: 'Configure background task processing settings',
		tab: 'admin',
		section: 'Background tasks'
	},
	{
		label: 'System prompt',
		description: 'Configure the system prompt used for all conversations',
		tab: 'admin',
		section: 'System prompt'
	},
	{
		label: 'Personal memory',
		description: 'Configure personal memory feature for users',
		tab: 'admin',
		section: 'Personal memory'
	},
	{
		label: 'Personal tool servers',
		description: 'Configure whether users can add personal tool servers',
		tab: 'admin',
		section: 'Personal tool servers'
	},
	{
		label: 'Web search',
		description: 'Configure web search integration for the AI',
		tab: 'admin',
		section: 'Web search'
	},
	{
		label: 'Image generation',
		description: 'Configure image generation capabilities',
		tab: 'admin',
		section: 'Image generation'
	},
	{
		label: 'Knowledge base',
		description: 'Manage knowledge base and document retrieval',
		tab: 'admin',
		section: 'Knowledge base'
	},
	{
		label: 'API key',
		description: 'Generate and manage API key for programmatic access',
		tab: 'api-keys',
		section: 'API key'
	},
	{
		label: 'API key expiration',
		description: 'Set expiration period for your API key',
		tab: 'api-keys',
		section: 'API key'
	},
	{
		label: 'Revoke API key',
		description: 'Revoke your current API key',
		tab: 'api-keys',
		section: 'API key'
	}
];

function highlightMatches(text: string, query: string): HighlightSpan[] {
	if (!query) return [{ text, match: false }];

	const lower = text.toLowerCase();
	const queryLower = query.toLowerCase();
	const spans: HighlightSpan[] = [];
	let pos = 0;

	while (pos < text.length) {
		const idx = lower.indexOf(queryLower, pos);
		if (idx === -1) {
			spans.push({ text: text.slice(pos), match: false });
			break;
		}
		if (idx > pos) {
			spans.push({ text: text.slice(pos, idx), match: false });
		}
		spans.push({ text: text.slice(idx, idx + query.length), match: true });
		pos = idx + query.length;
	}

	return spans;
}

export function searchSettings(query: string, includeTabs?: string[]): GroupedResults[] {
	const trimmed = query.trim();
	if (!trimmed) return [];

	const queryLower = trimmed.toLowerCase();

	const filtered = SETTINGS_ENTRIES.filter((entry) => {
		if (includeTabs && !includeTabs.includes(entry.tab)) return false;

		return (
			entry.label.toLowerCase().includes(queryLower) ||
			entry.description.toLowerCase().includes(queryLower) ||
			entry.section.toLowerCase().includes(queryLower) ||
			(TAB_LABELS[entry.tab] ?? '').toLowerCase().includes(queryLower)
		);
	});

	const grouped: Record<string, SearchResult[]> = {};

	for (const entry of filtered) {
		const bucket = grouped[entry.tab] ?? [];
		bucket.push({
			entry,
			highlights: {
				label: highlightMatches(entry.label, trimmed),
				description: highlightMatches(entry.description, trimmed),
				section: highlightMatches(entry.section, trimmed)
			}
		});
		grouped[entry.tab] = bucket;
	}

	const tabOrder = [
		'profile',
		'chat',
		'display',
		'accessibility',
		'account',
		'shortcuts',
		'tools',
		'api-keys',
		'admin'
	];
	const result: GroupedResults[] = [];

	for (const tab of tabOrder) {
		const bucket = grouped[tab];
		if (bucket && bucket.length > 0) {
			result.push({
				tab,
				tabLabel: TAB_LABELS[tab] ?? tab,
				results: bucket
			});
		}
	}

	return result;
}

export function getTabLabels(): Record<string, string> {
	return TAB_LABELS;
}

const MAX_RECENT = 5;
let recentSearches: string[] = $state([]);

export function addRecentSearch(query: string): void {
	const trimmed = query.trim();
	if (!trimmed) return;

	recentSearches = [trimmed, ...recentSearches.filter((s) => s !== trimmed)].slice(0, MAX_RECENT);
}

export function getRecentSearches(): string[] {
	return recentSearches;
}

export function clearRecentSearches(): void {
	recentSearches = [];
}
