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
import type { ApprovalRequest } from '../personalToolServers/types.ts';
import { externalAction } from './activity.ts';

type Field = [label: string, value: string];
interface Summary {
	question: string;
	fields: Field[];
}

// Summarize only flat, fully accounted-for arguments. Repeated keys, unexpected
// options and unsupported shapes must stay visible in their original form.
function parameters(raw: string): Record<string, string> | null {
	try {
		const parsed: unknown = JSON.parse(raw);
		if (!parsed || typeof parsed !== 'object' || Array.isArray(parsed)) return null;
		const entries = Object.entries(parsed);
		if (entries.some(([, v]) => typeof v !== 'string' || !v.trim() || /[\p{Cc}\p{Cf}]/u.test(v)))
			return null;
		const compact = raw.replace(/"(?:[^"\\]|\\.)*"|\s+/gu, (part) =>
			part.startsWith('"') ? part : ''
		);
		if (JSON.stringify(parsed) !== compact) return null;
		return parsed as Record<string, string>;
	} catch {
		return null;
	}
}

function summarize(name: string, args: Record<string, string>): Summary | null {
	const keys = Object.keys(args);
	if (keys.length === 1) {
		if (name === 'search_conversations' && args.query)
			return { question: 'Search previous conversations?', fields: [['Search for', args.query]] };
		if (name === 'read_document' && args.path)
			return { question: 'Read a document?', fields: [['File', args.path]] };
		if (name === 'read_conversation' && args.title)
			return { question: 'Read a conversation?', fields: [['Conversation', args.title]] };
		if (name === 'delete_file' && args.path)
			return { question: 'Delete this file?', fields: [['File', args.path]] };
	}
	if (
		name === 'send_email' &&
		args.to &&
		keys.every((k) => ['to', 'subject', 'cc', 'bcc', 'body'].includes(k))
	) {
		const fields: Field[] = [['To', args.to]];
		if (args.cc) fields.push(['Cc', args.cc]);
		if (args.bcc) fields.push(['Bcc', args.bcc]);
		if (args.subject) fields.push(['Subject', args.subject]);
		if (args.body) fields.push(['Message', args.body]);
		return { question: 'Send an email?', fields };
	}
	return null;
}

export function presentApproval(request: ApprovalRequest) {
	const operation = externalAction(request.toolName);
	const args = parameters(request.arguments);
	// The server confirms the connection, not the service's description or behavior.
	const matches =
		operation &&
		operation.personal === request.isPersonal &&
		operation.server === request.serverName;
	const summary = matches && args ? summarize(operation.name, args) : null;
	return {
		service: matches ? operation.server : null,
		summary,
		personal: request.isPersonal && request.toolName.startsWith('personal::')
	};
}
