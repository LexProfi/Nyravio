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

type Scalar = string | number | boolean;
type Parameters = Record<string, Scalar | Scalar[]>;

function scalar(value: unknown): value is Scalar {
	if (typeof value === 'string') return !/[\p{Cc}\p{Cf}\p{Cs}\p{Zl}\p{Zp}]/u.test(value);
	if (typeof value === 'number')
		return Number.isFinite(value) && (!Number.isInteger(value) || Number.isSafeInteger(value));
	return typeof value === 'boolean';
}

// Compare the complete token sequence before using parsed values. JSON.parse
// alone silently drops duplicate keys and rounds some numeric literals.
function parameters(raw: string): Parameters | null {
	if (raw.length > 16384) return null;
	try {
		const parsed: unknown = JSON.parse(raw);
		if (!parsed || typeof parsed !== 'object' || Array.isArray(parsed)) return null;
		for (const value of Object.values(parsed)) {
			if (!scalar(value) && !(Array.isArray(value) && value.length <= 64 && value.every(scalar)))
				return null;
		}
		const compact = raw.replace(/"(?:[^"\\]|\\.)*"|\s+/gu, (part) =>
			part.startsWith('"') ? part : ''
		);
		return JSON.stringify(parsed) === compact ? (parsed as Parameters) : null;
	} catch {
		return null;
	}
}

function parameterRows(args: Parameters) {
	const rows = [];
	const seen = new Set<string>();
	for (const [key, value] of Object.entries(args)) {
		if (rows.length >= 48 || !/^[A-Za-z][A-Za-z0-9]*(?:_[A-Za-z0-9]+)*$/.test(key)) return null;
		const words = key.replaceAll('_', ' ').replace(/([a-z0-9])([A-Z])/g, '$1 $2');
		const label = words.charAt(0).toUpperCase() + words.slice(1);
		const identity = label.toLowerCase().replaceAll(' ', '');
		if (seen.has(identity)) return null;
		seen.add(identity);
		rows.push({ key, label, value });
	}
	return rows;
}

export function displayParameter(value: Scalar) {
	if (typeof value !== 'string') return String(value);
	// Keep an empty string, a numeric identifier and a boolean-looking string
	// distinguishable from an absent value or a different JSON type.
	return !value ||
		value.trim() !== value ||
		/^(?:true|false|null|\[\])$/.test(value) ||
		value.startsWith('"') ||
		Number.isFinite(Number(value))
		? JSON.stringify(value)
		: value;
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
	const strings = (args: Parameters): args is Record<string, string> =>
		Object.values(args).every((v) => typeof v === 'string' && !!v.trim());
	const summary = matches && args && strings(args) ? summarize(operation.name, args) : null;
	const rows = matches && args && !summary ? parameterRows(args) : null;
	return {
		action: matches && rows ? operation.name : null,
		rows,
		service: matches ? operation.server : null,
		summary,
		personal: request.isPersonal && request.toolName.startsWith('personal::')
	};
}
