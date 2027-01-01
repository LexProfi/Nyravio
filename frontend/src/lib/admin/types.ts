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
	registrationId?: string | null;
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

// --- User Admin ---

export type UserRole = 'USER' | 'ADMIN' | 'SYSTEM_ADMIN';

export interface UserAdminResponse {
	id: string;
	email: string;
	displayName: string;
	role: UserRole;
	enabled: boolean;
	mfaEnabled: boolean;
	locked: boolean;
	lockedUntil: string | null;
	lastActive: string | null;
	createdAt: string;
	updatedAt: string;
}

export interface UserAdminPage {
	content: UserAdminResponse[];
	totalElements: number;
	totalPages: number;
	size: number;
	number: number;
}

export interface UpdateUserAdminRequest {
	displayName?: string;
	role?: UserRole;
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

// --- Model Management ---

export type ModelVisibility = 'PRIVATE' | 'GROUP_RESTRICTED' | 'TENANT_WIDE' | 'OPERATOR_ONLY';
export type ModelOrigin = 'DISCOVERED' | 'MANUAL' | 'CLONED' | 'IMPORTED';
export type ModelCapability =
	| 'TEXT_INPUT'
	| 'TEXT_OUTPUT'
	| 'STREAMING'
	| 'VISION_INPUT'
	| 'AUDIO_INPUT'
	| 'AUDIO_OUTPUT'
	| 'FUNCTION_CALLING'
	| 'PARALLEL_FUNCTION_CALLING'
	| 'STRUCTURED_OUTPUT_JSON'
	| 'STRUCTURED_OUTPUT_SCHEMA'
	| 'STRUCTURED_OUTPUT_WITH_TOOLS'
	| 'REASONING_TRACE'
	| 'DEVELOPER_INSTRUCTIONS'
	| 'COMPLETION_TOKEN_LIMIT'
	| 'RESTRICTED_SAMPLING'
	| 'LOCAL_TOP_K'
	| 'LOCAL_STREAM_USAGE'
	| 'ADAPTIVE_THINKING'
	| 'MULTIMODAL_TOOL_RESULTS'
	| 'THINKING_LEVEL'
	| 'LONG_CONTEXT'
	| 'WEB_SEARCH'
	| 'CODE_INTERPRETER'
	| 'IMAGE_GENERATION';

export interface AdminModelResponse {
	id: string;
	ownerId: string;
	displayName: string;
	shortDescription: string | null;
	longDescription: string | null;
	baseModelId: string;
	providerConnectionId: string | null;
	promptProfile?: string | null;
	customSystemPrompt: string | null;
	parameterOverrides: string | null;
	capabilities: string | null;
	contextWindow: number | null;
	maxOutputTokens: number | null;
	visibility: ModelVisibility;
	accessGroupIds: string | null;
	defaultModel: boolean;
	pinned: boolean;
	displayOrder: number;
	tags: string | null;
	pricingInputPerM: number | null;
	pricingOutputPerM: number | null;
	costTier: string | null;
	iconBadge: string | null;
	locked: boolean;
	deleted: boolean;
	deletedAt: string | null;
	origin: ModelOrigin;
	metadata: string | null;
	createdAt: string;
	updatedAt: string;
	updatedBy: string | null;
}

export interface AdminCreateModelRequest {
	displayName: string;
	baseModelId: string;
	shortDescription?: string;
	longDescription?: string;
	providerConnectionId?: string;
	promptProfile?: string;
	customSystemPrompt?: string;
	parameterOverrides?: string;
	capabilities?: string;
	contextWindow?: number;
	maxOutputTokens?: number;
	visibility?: ModelVisibility;
	accessGroupIds?: string;
	tags?: string;
	pricingInputPerM?: number;
	pricingOutputPerM?: number;
	costTier?: string;
	iconBadge?: string;
	metadata?: string;
}

// --- LLM Providers ---

export type LlmProviderType = 'OPENAI_COMPATIBLE' | 'ANTHROPIC' | 'GOOGLE' | 'LOCAL';

export interface ConnectionTimeouts {
	connectSeconds: number | null;
	readSeconds: number | null;
	streamSeconds: number | null;
}

export interface ProviderConnectionRequest {
	connectionName?: string | null;
	providerType: LlmProviderType;
	baseUrl: string;
	credential?: string;
	managedCredential?: boolean;
	authStrategy: AuthStrategy;
	enabled: boolean;
	allowedModels?: string[];
	tags?: string[];
	customHeaders?: Record<string, string>;
	timeouts?: ConnectionTimeouts;
}

export interface ProtocolOption {
	flag: ModelCapability;
	label: string;
	hint: string;
	compatibility: boolean;
	protocols: LlmProviderType[];
}

export interface ProviderConnectionResponse {
	protocolOptions?: ProtocolOption[];
	connectionName?: string | null;
	providerType: LlmProviderType;
	connectionIndex: number;
	baseUrl: string;
	credentialHint: string | null;
	managedCredential?: boolean;
	authStrategy: AuthStrategy;
	enabled: boolean;
	allowedModels: string[] | null;
	tags: string[] | null;
	customHeaders: Record<string, string> | null;
	timeouts: ConnectionTimeouts | null;
}

type CheckState = 'VERIFIED' | 'FAILED' | 'UNKNOWN' | 'NOT_APPLICABLE';
export interface ConnectionTestResult {
	reason?: string;
	operation?: 'GET_MODEL' | 'LIST_MODELS';
	reachability?: CheckState;
	protocol?: CheckState;
	authentication?: CheckState;
	permission?: CheckState;
	model?: CheckState;
	generation?: CheckState;
	success: boolean;
	statusCode: number;
	responseTimeMs: number;
	error: string | null;
}

// --- Admin Config ---

export interface AdminConfigEntry<T = unknown> {
	moduleState?: string;
	configKey: string;
	value: T;
	description: string | null;
	updatedBy: string | null;
	updatedAt: string | null;
	version?: string;
}

export interface AdminConfigWriteRequest<T = unknown> {
	expectedVersion: string;
	value: T;
	description?: string;
}

export interface BackgroundTasksConfig {
	autoTitlingEnabled?: boolean;
	localTaskModel?: string;
	externalTaskModel?: string;
	titleGenerationPrompt?: string;
	syncTimeoutSeconds?: number;
	titleMaxOutputTokens?: number;
	followUpSuggestionsEnabled?: boolean;
	followUpGenerationPrompt?: string;
	followUpSuggestionMaxOutputTokens?: number;
	autocompleteEnabled?: boolean;
	autocompleteMaxInputLength?: number;
	emojiGenerationPrompt?: string;
	autocompleteGenerationPrompt?: string;
	imagePromptGenerationPrompt?: string;
	voiceModePromptOverride?: string;
	autocompleteMaxOutputTokens?: number;
	defaultMaxOutputTokens?: number;
}

export interface PersonalMemoryConfig {
	memoryToolInstruction?: string;
	userProfileOpeningLine?: string;
	userProfileTrailingLine?: string;
	memoryModuleEnabled?: boolean;
	autoInjectionEnabled?: boolean;
	toolExposureEnabled?: boolean;
	maxFactsPerUser?: number;
	topKRetrieval?: number;
	minRelevanceScore?: number;
	perConversationMemoryExtractionDefault?: boolean;
}

export interface PersonalToolServersConfig {
	enabled?: boolean;
	maxServersPerUser?: number;
	blanketApprovalRequired?: boolean;
	trustLevelsEnabled?: boolean;
	persistentTrustEnabled?: boolean;
	adminAuditVisible?: boolean;
	complianceVisible?: boolean;
}

export interface ImageGenerationConfig {
	providerConnectionId?: string;
	endpoint?: string;
	modelId?: string;
	outputFormat?: string;
	enabled?: boolean;
	defaultProvider?: string;
	dailyQuotaPerTenant?: number;
	hourlyLimitPerUser?: number;
	safetyEnabled?: boolean;
	safetyBlocklist?: string[];
	maxImagesPerRequest?: number;
	allowedSizes?: string[];
	defaultSize?: string;
	defaultQuality?: string;
	defaultStyle?: string;
	callTimeoutSeconds?: number;
	downloadTimeoutSeconds?: number;
}

export interface WebSearchConfig {
	enabled?: boolean;
	provider?: string;
	resultCount?: number;
	credential?: string;
	selfHostedUrl?: string;
	timeoutSeconds?: number;
	maxQueryLength?: number;
	maxContentLength?: number;
	toolModeEnabled?: boolean;
}

export interface SystemPromptCascadeConfig {
	default?: string;
	policy?: string;
	threadOverrideMode?: 'replace' | 'append';
}

export interface AdminUpdateModelRequest {
	clearFields?: string[];
	displayName?: string;
	baseModelId?: string;
	shortDescription?: string;
	longDescription?: string;
	providerConnectionId?: string;
	promptProfile?: string;
	customSystemPrompt?: string;
	parameterOverrides?: string;
	capabilities?: string;
	contextWindow?: number;
	maxOutputTokens?: number;
	visibility?: ModelVisibility;
	accessGroupIds?: string;
	pinned?: boolean;
	displayOrder?: number;
	tags?: string;
	pricingInputPerM?: number;
	pricingOutputPerM?: number;
	costTier?: string;
	iconBadge?: string;
	locked?: boolean;
	metadata?: string;
}

export interface SpeechToTextConfig {
	providerConnectionId?: string;
	enabled?: boolean;
	defaultProvider?: string;
	defaultLanguage?: string;
	maxDurationSeconds?: number;
	maxFileSizeMb?: number;
	allowedFormats?: string[];
	whisperModel?: string;
	whisperEndpoint?: string;
	callTimeoutSeconds?: number;
}
