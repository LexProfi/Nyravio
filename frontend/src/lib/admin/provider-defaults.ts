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

import type { LlmProviderType, AuthStrategy } from './types.ts';
export type ProviderOption = {
	type: LlmProviderType;
	label: string;
	description: string;
	baseUrl: string;
	needsKey: boolean;
	authStrategy: AuthStrategy;
};

export const PROVIDERS: ProviderOption[] = [
	{
		type: 'OPENAI_COMPATIBLE',
		label: 'OpenAI',
		description: 'GPT-4o, o1, and compatible APIs',
		baseUrl: 'https://api.openai.com',
		needsKey: true,
		authStrategy: 'BEARER_TOKEN'
	},
	{
		type: 'ANTHROPIC',
		label: 'Anthropic',
		description: 'Claude models',
		baseUrl: 'https://api.anthropic.com',
		needsKey: true,
		authStrategy: 'CUSTOM_HEADER'
	},
	{
		type: 'GOOGLE',
		label: 'Google AI',
		description: 'Gemini models',
		baseUrl: 'https://generativelanguage.googleapis.com',
		needsKey: true,
		authStrategy: 'CUSTOM_HEADER'
	},
	{
		type: 'LOCAL',
		label: 'Local (Ollama)',
		description: 'Self-hosted models',
		baseUrl: 'http://localhost:11434',
		needsKey: false,
		authStrategy: 'NONE'
	}
];
