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

export type ToolServerProtocol = 'STRUCTURED' | 'DECLARATIVE';
export type AuthStrategy = 'BEARER_TOKEN' | 'CUSTOM_HEADER' | 'MCP_OAUTH' | 'NONE';

export interface PersonalToolServerRequest {
	displayName: string;
	protocol: ToolServerProtocol;
	endpoint: string;
	authStrategy: AuthStrategy;
	authCredential?: string;
	authHeaderName?: string;
	enabled: boolean;
	description?: string;
}

export interface PersonalToolServerResponse {
	id: string;
	displayName: string;
	protocol: ToolServerProtocol;
	endpoint: string;
	authStrategy: AuthStrategy;
	authCredentialRedacted: string | null;
	authHeaderName: string | null;
	enabled: boolean;
	description: string | null;
	createdAt: string;
	updatedAt: string;
}

export interface ToolSummary {
	name: string;
	description: string | null;
}

export interface ConnectionVerifyResponse {
	success: boolean;
	serverName: string | null;
	serverVersion: string | null;
	toolCount: number;
	tools: ToolSummary[];
	errorMessage: string | null;
	responseTimeMs: number;
}

export interface DiscoveredTool {
	name: string;
	description: string | null;
	inputSchema: string | null;
}

export interface ToolDiscoveryResponse {
	serverId: string;
	serverName: string | null;
	tools: DiscoveredTool[];
}

export type TrustLevel = 'ASK' | 'SESSION' | 'ALWAYS';

export interface ToolTrustPreference {
	sessionReset?: boolean;
	qualifiedToolName: string;
	trustLevel: TrustLevel;
	updatedAt: string;
}

export interface ApprovalRequest {
	toolCallId?: string;
	submitting?: boolean;
	decisionError?: string;
	approvalId: string;
	toolName: string;
	toolDescription: string | null;
	arguments: string;
	serverName: string;
	isPersonal: boolean;
	expiresAt?: number;
	trustCeiling?: 'ASK' | 'SESSION' | 'ALWAYS';
}

export type ApprovalDecisionType = 'APPROVED' | 'REJECTED' | 'CANCELLED';
