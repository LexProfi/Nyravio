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
export type SetupHint = 'connect' | 'disabled' | 'register' | 'unroutable' | 'access';
export type Readiness = SetupHint | 'loading' | 'error' | 'ready';

export function readiness(
	count: number,
	pending: boolean,
	error: string,
	hint: SetupHint
): Readiness {
	if (count) return 'ready';
	if (error) return 'error';
	return pending ? 'loading' : hint;
}

type Guidance = {
	title: string;
	message: string;
	action: string;
	section?: 'providers' | 'models';
};

export function guidance(state: Readiness, admin: boolean): Guidance {
	switch (state) {
		case 'loading':
			return { title: 'Checking your workspace', message: 'Loading available models…', action: '' };
		case 'error':
			return {
				title: 'Could not load models',
				message: 'Check your connection and try again.',
				action: 'Try again'
			};
		case 'ready':
			return {
				title: 'Start your first conversation',
				message: 'Send a message to begin. You can edit the prompt below or write your own.',
				action: 'Send message'
			};
	}
	if (admin) {
		switch (state) {
			case 'connect':
				return {
					title: 'Connect an AI provider',
					message: 'Connect a local or hosted provider to start setting up chat.',
					action: 'Connect provider',
					section: 'providers'
				};
			case 'register':
				return {
					title: 'Add your first model',
					message: 'Choose a model from your connected provider to start chatting.',
					action: 'Add model',
					section: 'models'
				};
			case 'disabled':
				return {
					title: 'Enable a connection',
					message: 'Your provider connections are disabled. Enable one to use it for chat.',
					action: 'Manage connections',
					section: 'providers'
				};
			case 'unroutable':
				return {
					title: 'Check model connections',
					message:
						'No model has a matching enabled connection. Check the provider and model settings.',
					action: 'Manage connections',
					section: 'providers'
				};
		}
	}
	return {
		title: 'Chat is not available yet',
		message:
			state === 'unroutable'
				? 'No available model has a working configuration. Ask your administrator to review model connections.'
				: 'Ask your administrator for access to a configured chat model.',
		action: 'Continue to workspace'
	};
}
