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

import type {
	AdminModelResponse,
	AdminCreateModelRequest,
	AdminUpdateModelRequest
} from '#lib/admin/types.ts';

const clearable = [
	'shortDescription',
	'longDescription',
	'parameterOverrides',
	'contextWindow',
	'maxOutputTokens',
	'tags',
	'pricingInputPerM',
	'pricingOutputPerM',
	'costTier',
	'iconBadge',
	'metadata'
] as const;
export function groupIds(value: string): string[] {
	if (!value.trim()) return [];
	if (!value.trimStart().startsWith('['))
		return value
			.split(',')
			.map((v) => v.trim())
			.filter(Boolean);
	try {
		const parsed = JSON.parse(value);
		return Array.isArray(parsed) ? parsed.filter((id) => typeof id === 'string') : [];
	} catch {
		return [];
	}
}
export function modelDraft(model?: AdminModelResponse) {
	return {
		populated: clearable.filter((k) => model?.[k] != null),
		originalCapabilities: model?.capabilities,
		displayName: model?.displayName ?? '',
		baseModelId: model?.baseModelId ?? '',
		shortDescription: model?.shortDescription ?? '',
		iconBadge: model?.iconBadge ?? '',
		providerConnectionId: model?.providerConnectionId ?? '',
		promptProfile: model?.promptProfile ?? (model ? '' : 'GENERAL'),
		customSystemPrompt: model?.customSystemPrompt ?? '',
		parameterOverrides: model?.parameterOverrides ?? '',
		contextWindow: model?.contextWindow?.toString() ?? '',
		maxOutputTokens: model?.maxOutputTokens?.toString() ?? '',
		visibility: model?.visibility ?? 'TENANT_WIDE',
		accessGroupIds: model?.accessGroupIds ?? '',
		pricingInputPerM: model?.pricingInputPerM?.toString() ?? '',
		pricingOutputPerM: model?.pricingOutputPerM?.toString() ?? '',
		costTier: model?.costTier ?? '',
		pinned: model?.pinned ?? false,
		displayOrder: String(model?.displayOrder ?? 0),
		locked: model?.locked ?? false,
		longDescription: model?.longDescription ?? '',
		tags: model?.tags ?? '',
		metadata: model?.metadata ?? ''
	};
}

type ModelDraft = ReturnType<typeof modelDraft>;

export function parseCapabilities(raw: string | null): string[] {
	if (raw?.trimStart().startsWith('{')) return [];
	return raw
		? raw
				.split(',')
				.map((value) => value.trim().toUpperCase())
				.filter(Boolean)
		: [];
}

function optStr(val: string): string | undefined {
	const trimmed = val.trim();
	return trimmed.length > 0 ? trimmed : undefined;
}

export function isValidJsonOrEmpty(val: string): boolean {
	if (!val.trim()) return true;
	try {
		JSON.parse(val.trim());
		return true;
	} catch {
		return false;
	}
}

import { integer } from '#lib/admin/numbers.ts';
function optNum(val: string): number | undefined {
	if (!val.trim()) return undefined;
	if (!/^\d+(?:\.\d+)?$/.test(val.trim()) || !Number.isFinite(Number(val)))
		throw new Error('Enter a valid non-negative number.');
	return Number(val);
}

export function buildCreateRequest(
	draft: ModelDraft,
	capabilities: ReadonlySet<string>
): AdminCreateModelRequest {
	const req: AdminCreateModelRequest = {
		displayName: draft.displayName.trim(),
		baseModelId: draft.baseModelId.trim()
	};
	req.shortDescription = optStr(draft.shortDescription);
	req.iconBadge = optStr(draft.iconBadge);
	req.providerConnectionId = optStr(draft.providerConnectionId);
	if (draft.promptProfile) req.promptProfile = draft.promptProfile;
	else req.customSystemPrompt = optStr(draft.customSystemPrompt);
	req.parameterOverrides = optStr(draft.parameterOverrides);
	if (capabilities.size > 0) req.capabilities = [...capabilities].join(',');
	req.contextWindow = optNum(draft.contextWindow);
	req.maxOutputTokens = optNum(draft.maxOutputTokens);
	req.visibility = draft.visibility;
	if (draft.visibility === 'GROUP_RESTRICTED')
		req.accessGroupIds = JSON.stringify(groupIds(draft.accessGroupIds));
	req.pricingInputPerM = optNum(draft.pricingInputPerM);
	req.pricingOutputPerM = optNum(draft.pricingOutputPerM);
	req.costTier = optStr(draft.costTier);
	req.longDescription = optStr(draft.longDescription);
	req.tags = optStr(draft.tags);
	req.metadata = optStr(draft.metadata);
	return req;
}

export function buildUpdateRequest(
	draft: ModelDraft,
	capabilities: ReadonlySet<string>
): AdminUpdateModelRequest {
	const req: AdminUpdateModelRequest = buildCreateRequest(draft, capabilities);
	const previous = new Set(parseCapabilities(draft.originalCapabilities ?? null));
	if (draft.originalCapabilities?.trimStart().startsWith('{')) delete req.capabilities;
	else if (
		draft.originalCapabilities &&
		previous.size === capabilities.size &&
		[...previous].every((k) => capabilities.has(k))
	)
		req.capabilities = draft.originalCapabilities;
	else if (!capabilities.size && previous.size) req.capabilities = '';
	req.providerConnectionId = draft.providerConnectionId.trim();
	if (!draft.promptProfile) req.customSystemPrompt = draft.customSystemPrompt.trim();
	const clear = draft.populated.filter((key) => !draft[key].trim());
	if (clear.length) req.clearFields = clear;
	req.pinned = draft.pinned;
	req.displayOrder = integer(draft.displayOrder, -2147483648);
	req.locked = draft.locked;
	return req;
}
