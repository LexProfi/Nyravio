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

export type FederationProtocol = 'OIDC' | 'SAML';

export interface FederationProviderRequest {
	providerName: string;
	protocol: FederationProtocol;
	enabled?: boolean;
	issuerUrl?: string;
	clientId?: string;
	clientSecretRef?: string;
	scopes?: string;
	idpEntityId?: string;
	idpSsoUrl?: string;
	spEntityId?: string;
	idpCertificates?: string;
	emailAttribute?: string;
	displayNameAttribute?: string;
	roleAttribute?: string;
	defaultRole?: string;
	jitProvisioning?: boolean;
}

export interface FederationProviderResponse {
	id: string;
	tenantId: string;
	providerName: string;
	protocol: FederationProtocol;
	enabled: boolean;
	issuerUrl: string | null;
	clientId: string | null;
	scopes: string | null;
	idpEntityId: string | null;
	idpSsoUrl: string | null;
	spEntityId: string | null;
	emailAttribute: string | null;
	displayNameAttribute: string | null;
	roleAttribute: string | null;
	defaultRole: string | null;
	jitProvisioning: boolean;
	createdAt: string;
	updatedAt: string;
}

export type PressureMode = 'NORMAL' | 'SOFT_COMPRESSION' | 'HARD_COMPRESSION' | 'EMERGENCY';

export type ContentClass =
	| 'BASE_INSTRUCTIONS'
	| 'RUNTIME_NOTES'
	| 'TOOL_DESCRIPTIONS'
	| 'DURABLE_USER_FACTS'
	| 'CONDENSED_HISTORY'
	| 'PRIOR_EXCERPTS'
	| 'RETRIEVED_KNOWLEDGE'
	| 'REFERENCED_TURNS'
	| 'MULTIMODAL_CONTENT'
	| 'RECENT_RAW_HISTORY'
	| 'TOOL_RESOURCES'
	| 'CURRENT_INTERACTION';

export interface ClassDecision {
	contentClass: ContentClass;
	allocatedTokens: number;
	actualTokens: number;
	itemCount: number;
	included: boolean;
	degraded: boolean;
	degradationReason: string | null;
	topConfidence: number;
}

export interface TelemetryRecord {
	correlationId: string;
	conversationId: string;
	normalizedModelId: string;
	totalPromptTokens: number;
	reservedOutputTokens: number;
	totalAvailableBudget: number;
	utilizationRatio: number;
	pressureMode: PressureMode;
	assemblyDurationMillis: number;
	timestampEpochMillis: number;
	classDecisions: ClassDecision[];
}

export interface TelemetryResponse {
	enabled: boolean;
	records?: TelemetryRecord[];
	groupedByModel?: Record<string, TelemetryRecord[]>;
}

export interface AdminCustomInstructionsResponse {
	userId: string;
	customInstructions: string | null;
}

export type ToolServerProtocol = 'STRUCTURED' | 'DECLARATIVE';
export type AuthStrategy = 'BEARER_TOKEN' | 'CUSTOM_HEADER' | 'CLOUD_KEY_VERSIONED' | 'NONE';
export type WriteActionDefault = 'REQUIRE_CONFIRMATION' | 'ALLOW' | 'DENY';
export type HealthStatus = 'UNKNOWN' | 'HEALTHY' | 'DEGRADED' | 'UNREACHABLE';

export interface ToolServerRequest {
	displayName: string;
	protocol: ToolServerProtocol;
	endpoint: string;
	authStrategy: AuthStrategy;
	authCredential?: string;
	authHeaderName?: string;
	enabled: boolean;
	description?: string;
	writeActionDefault: WriteActionDefault;
	accessGroups?: string[];
}

export interface ToolServerResponse {
	id: string;
	displayName: string;
	protocol: ToolServerProtocol;
	endpoint: string;
	authStrategy: AuthStrategy;
	authCredentialRedacted: string | null;
	authHeaderName: string | null;
	enabled: boolean;
	description: string | null;
	writeActionDefault: WriteActionDefault;
	accessGroups: string[];
	createdAt: string;
	updatedAt: string;
	lastModifiedBy: string | null;
	healthStatus: HealthStatus;
	lastHealthCheck: string | null;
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

export interface HealthCheckResponse {
	serverId: string;
	status: HealthStatus;
	lastChecked: string | null;
	responseTimeMs: number;
	errorMessage: string | null;
}
